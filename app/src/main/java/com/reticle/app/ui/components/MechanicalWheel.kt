package com.reticle.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.theme.LocalHapticsEnabled
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * Pure, testable mechanics engine for [MechanicalWheel]:
 * - Fractional position accumulation (`dy > 0` downward decreases; `dy < 0` upward increases)
 * - Strict `[0, lastIndex]` clamping without wrapping or blocked-bound detent events
 * - Bounded velocity coasting target calculation
 */
@Stable
class WheelPhysics(
    val minIndex: Int,
    val maxIndex: Int,
    initialIndex: Int,
) {
    init {
        require(maxIndex >= minIndex) { "maxIndex must be >= minIndex" }
    }

    var position by mutableFloatStateOf(initialIndex.coerceIn(minIndex, maxIndex).toFloat())
        private set

    val selectedIndex: Int
        get() = position.roundToInt().coerceIn(minIndex, maxIndex)

    fun syncToIndex(index: Int) {
        position = index.coerceIn(minIndex, maxIndex).toFloat()
    }

    /**
     * Apply vertical drag delta in pixels (`dy` positive downward).
     * Returns `true` iff the nearest integer detent changed to a new valid index.
     */
    fun applyDragPx(dyPx: Float, stepPx: Float): Boolean {
        if (stepPx <= 0f) return false
        val before = selectedIndex
        position = (position - dyPx / stepPx).coerceIn(minIndex.toFloat(), maxIndex.toFloat())
        return selectedIndex != before
    }

    fun setPositionDirect(newPos: Float): Boolean {
        val before = selectedIndex
        position = newPos.coerceIn(minIndex.toFloat(), maxIndex.toFloat())
        return selectedIndex != before
    }

    fun stepBy(delta: Int): Boolean {
        val before = selectedIndex
        val next = (before + delta).coerceIn(minIndex, maxIndex)
        position = next.toFloat()
        return next != before
    }

    /**
     * Compute bounded coasting target index from fling vertical velocity (`px/s`).
     * Upward fling (`velocityY < 0`) increases index; downward fling decreases index.
     */
    fun computeFlingTargetIndex(velocityYPxPerSec: Float, stepPx: Float, maxCoastSteps: Int = 24): Int {
        if (stepPx <= 0f || abs(velocityYPxPerSec) < stepPx * 3.5f) {
            return selectedIndex
        }
        val rawSteps = (-velocityYPxPerSec / (stepPx * 8.5f))
        val boundedSteps = rawSteps.coerceIn(-maxCoastSteps.toFloat(), maxCoastSteps.toFloat())
        return (position + boundedSteps).roundToInt().coerceIn(minIndex, maxIndex)
    }
}

/**
 * Value definitions for Reticle's two mechanical wheels.
 * - Frames: 1..9999 integer step 1
 * - Interval: 0.5s..3600.0s in 0.1s (100 ms) increments (natively supported by Python CaptureScheduler float interval_s > 0)
 */
object WheelSpecs {
    const val MIN_FRAMES = 1
    const val MAX_FRAMES = 9999

    // Interval stored in tenths of a second (5 = 0.5s, 50 = 5.0s, 36000 = 3600.0s)
    const val MIN_INTERVAL_TENTHS = 5
    const val MAX_INTERVAL_TENTHS = 36000

    fun formatFrames(frames: Int): String = frames.toString()

    fun formatIntervalTenths(tenths: Int): String {
        val whole = tenths / 10
        val frac = tenths % 10
        return "$whole.${frac}s"
    }

    fun secondsToTenths(seconds: Double?): Int {
        if (seconds == null || !seconds.isFinite() || seconds <= 0.0) return 50
        return (seconds * 10.0).roundToInt().coerceIn(MIN_INTERVAL_TENTHS, MAX_INTERVAL_TENTHS)
    }

    fun tenthsToSeconds(tenths: Int): Double = tenths.coerceIn(MIN_INTERVAL_TENTHS, MAX_INTERVAL_TENTHS) / 10.0
}

/**
 * Tactile vertical mechanical wheel (`11`–`14`):
 * - Fixed label above stationary centered value
 * - Shows only immediate previous (above label) and next (below value) neighbours at 36% ink
 *   while active/moving and for 1000 ms after settling, fading out over 150 ms
 * - Upward swipe increases, downward swipe decreases (`32 dp` per step)
 * - Accumulates sub-step drags, bounded velocity coasting + spring settle, cancellable mid-fling
 * - Single soft haptic tick per changed detent when haptics enabled (never at blocked bounds)
 * - Adjustable TalkBack actions, keyboard Up/Down stepping, and double-tap / action exact entry
 */
@Composable
fun MechanicalWheel(
    wheelId: String,
    label: String,
    selectedIndex: Int,
    minIndex: Int,
    maxIndex: Int,
    formatValue: (Int) -> String,
    activeWheelId: String?,
    previewEpoch: Int,
    enabled: Boolean,
    onActivate: (String) -> Unit,
    onMovingChange: (Boolean) -> Unit,
    onCommitIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    inactiveDisplayText: String? = null,
    parseExactInput: ((String) -> Int?)? = null,
    forcePreviewVisibleForScreenshot: Boolean = false,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val stepPx = with(density) { 32.dp.toPx() }
    val physics = remember(minIndex, maxIndex) { WheelPhysics(minIndex, maxIndex, selectedIndex) }

    var moving by remember { mutableStateOf(false) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var showExactDialog by remember { mutableStateOf(false) }

    // Keep wheel synchronized with authoritative form state when not actively moving.
    LaunchedEffect(selectedIndex, moving) {
        if (!moving && physics.selectedIndex != selectedIndex) {
            physics.syncToIndex(selectedIndex)
        }
    }

    // Exact neighbour visibility timing: visible while active/moving + 1000 ms hold after snap -> 150 ms fade.
    val neighbourAlphaAnim = remember { Animatable(if (forcePreviewVisibleForScreenshot) 0.36f else 0f) }
    LaunchedEffect(activeWheelId, previewEpoch, moving, enabled, forcePreviewVisibleForScreenshot) {
        if (forcePreviewVisibleForScreenshot) {
            neighbourAlphaAnim.snapTo(0.36f)
            return@LaunchedEffect
        }
        val isActive = enabled && activeWheelId == wheelId
        if (!isActive) {
            neighbourAlphaAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = if (motionEnabled) 150 else 0),
            )
            return@LaunchedEffect
        }
        val fadeInJob = launch {
            neighbourAlphaAnim.animateTo(
                targetValue = 0.36f,
                animationSpec = tween(durationMillis = if (motionEnabled) 80 else 0),
            )
        }
        if (!moving) {
            delay(1_000L)
            fadeInJob.cancel()
            neighbourAlphaAnim.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = if (motionEnabled) 150 else 0),
            )
        }
    }
    val neighbourAlpha = neighbourAlphaAnim.value

    fun triggerDetentHaptic() {
        if (hapticsEnabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    fun cancelOngoingSettle() {
        settleJob?.cancel()
        settleJob = null
    }

    fun settleToTarget(targetIdx: Int) {
        cancelOngoingSettle()
        val clampedTarget = targetIdx.coerceIn(minIndex, maxIndex)
        if (!motionEnabled || abs(physics.position - clampedTarget.toFloat()) < 0.01f) {
            if (physics.setPositionDirect(clampedTarget.toFloat())) {
                triggerDetentHaptic()
            }
            moving = false
            onMovingChange(false)
            onCommitIndex(clampedTarget)
            return
        }
        moving = true
        onMovingChange(true)
        settleJob = scope.launch {
            try {
                val anim = Animatable(physics.position)
                anim.animateTo(
                    targetValue = clampedTarget.toFloat(),
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                ) {
                    if (physics.setPositionDirect(value)) {
                        triggerDetentHaptic()
                    }
                }
                physics.syncToIndex(clampedTarget)
                onCommitIndex(clampedTarget)
            } finally {
                moving = false
                onMovingChange(false)
            }
        }
    }

    val currentIdx = physics.selectedIndex
    val fractionalOffset = physics.position - currentIdx.toFloat() // in [-0.5, 0.5]
    val prevIdx = (currentIdx - 1).takeIf { it >= minIndex }
    val nextIdx = (currentIdx + 1).takeIf { it <= maxIndex }

    val activeFormatted = if (inactiveDisplayText != null) {
        inactiveDisplayText
    } else {
        formatValue(currentIdx)
    }

    val accessibilityActions = remember(enabled, currentIdx, minIndex, maxIndex, parseExactInput) {
        if (!enabled) {
            emptyList()
        } else {
            buildList {
                if (currentIdx < maxIndex) {
                    add(
                        CustomAccessibilityAction("Increase $label") {
                            cancelOngoingSettle()
                            onActivate(wheelId)
                            if (physics.stepBy(1)) {
                                triggerDetentHaptic()
                                onCommitIndex(physics.selectedIndex)
                            }
                            true
                        },
                    )
                }
                if (currentIdx > minIndex) {
                    add(
                        CustomAccessibilityAction("Decrease $label") {
                            cancelOngoingSettle()
                            onActivate(wheelId)
                            if (physics.stepBy(-1)) {
                                triggerDetentHaptic()
                                onCommitIndex(physics.selectedIndex)
                            }
                            true
                        },
                    )
                }
                if (parseExactInput != null) {
                    add(
                        CustomAccessibilityAction("Enter exact $label") {
                            showExactDialog = true
                            true
                        },
                    )
                }
            }
        }
    }

    Column(
        modifier = modifier
            .testTag("wheel_$wheelId")
            .widthIn(min = 84.dp)
            .defaultMinSize(minWidth = 84.dp, minHeight = 112.dp)
            .focusable(enabled = enabled)
            .onKeyEvent { event ->
                if (!enabled || event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> {
                        cancelOngoingSettle()
                        onActivate(wheelId)
                        if (physics.stepBy(1)) {
                            triggerDetentHaptic()
                            onCommitIndex(physics.selectedIndex)
                        }
                        true
                    }

                    Key.DirectionDown -> {
                        cancelOngoingSettle()
                        onActivate(wheelId)
                        if (physics.stepBy(-1)) {
                            triggerDetentHaptic()
                            onCommitIndex(physics.selectedIndex)
                        }
                        true
                    }

                    else -> false
                }
            }
            .pointerInput(enabled, wheelId) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        // Interrupt any ongoing fling immediately on finger-down and renew preview.
                        val wasSettling = settleJob?.isActive == true
                        cancelOngoingSettle()
                        if (wasSettling) {
                            moving = false
                            onMovingChange(false)
                            onCommitIndex(physics.selectedIndex)
                        }
                        onActivate(wheelId)
                        tryAwaitRelease()
                    },
                    onTap = {
                        cancelOngoingSettle()
                        moving = false
                        onMovingChange(false)
                        onActivate(wheelId)
                    },
                    onLongPress = {
                        if (parseExactInput != null) {
                            onActivate(wheelId)
                            showExactDialog = true
                        }
                    },
                )
            }
            .pointerInput(enabled, wheelId, stepPx) {
                if (!enabled) return@pointerInput
                val velocityTracker = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = {
                        cancelOngoingSettle()
                        velocityTracker.resetTracking()
                        moving = true
                        onMovingChange(true)
                        onActivate(wheelId)
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        if (physics.applyDragPx(dragAmount, stepPx)) {
                            triggerDetentHaptic()
                        }
                    },
                    onDragCancel = {
                        val snapIdx = physics.selectedIndex
                        physics.syncToIndex(snapIdx)
                        moving = false
                        onMovingChange(false)
                        onCommitIndex(snapIdx)
                    },
                    onDragEnd = {
                        val velY = velocityTracker.calculateVelocity().y
                        val target = physics.computeFlingTargetIndex(velY, stepPx)
                        settleToTarget(target)
                    },
                )
            }
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = activeFormatted
                customActions = accessibilityActions
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Upper neighbour slot (above fixed label, keeping surrounding layout stationary — matches 12.png / 13.png)
        Box(
            modifier = Modifier.height(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (prevIdx != null && inactiveDisplayText == null && neighbourAlpha > 0.005f) {
                val distScale = (1f - 0.12f * abs(-1f - fractionalOffset)).coerceIn(0.82f, 1f)
                Text(
                    text = formatValue(prevIdx),
                    color = colors.ink.copy(alpha = neighbourAlpha),
                    fontFamily = ReticleFontFamily,
                    fontSize = 15.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .testTag("wheel_${wheelId}_prev")
                        .graphicsLayer {
                            translationY = (-fractionalOffset) * (stepPx * 0.28f)
                            scaleX = distScale
                            scaleY = distScale
                        },
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Fixed label
        Text(
            text = label,
            color = colors.secondaryInk,
            fontFamily = ReticleFontFamily,
            fontSize = 13.sp,
            maxLines = 1,
        )

        Spacer(modifier = Modifier.height(4.dp))

        // Centered active value
        Box(
            modifier = Modifier.height(34.dp),
            contentAlignment = Alignment.Center,
        ) {
            val centerScale = (1f - 0.08f * abs(fractionalOffset)).coerceIn(0.92f, 1f)
            val centerAlpha = if (enabled || inactiveDisplayText != null) {
                (1f - 0.25f * abs(fractionalOffset)).coerceIn(0.75f, 1f)
            } else {
                0.78f
            }
            Text(
                text = activeFormatted,
                color = colors.ink.copy(alpha = centerAlpha),
                fontFamily = ReticleFontFamily,
                fontSize = 25.sp,
                fontWeight = FontWeight.Normal,
                style = TextStyle(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .testTag("wheel_${wheelId}_value")
                    .graphicsLayer {
                        translationY = (-fractionalOffset) * (stepPx * 0.35f)
                        scaleX = centerScale
                        scaleY = centerScale
                    },
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Lower neighbour slot (below centered value)
        Box(
            modifier = Modifier.height(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (nextIdx != null && inactiveDisplayText == null && neighbourAlpha > 0.005f) {
                val distScale = (1f - 0.12f * abs(1f - fractionalOffset)).coerceIn(0.82f, 1f)
                Text(
                    text = formatValue(nextIdx),
                    color = colors.ink.copy(alpha = neighbourAlpha),
                    fontFamily = ReticleFontFamily,
                    fontSize = 15.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier
                        .testTag("wheel_${wheelId}_next")
                        .graphicsLayer {
                            translationY = (-fractionalOffset) * (stepPx * 0.28f)
                            scaleX = distScale
                            scaleY = distScale
                        },
                )
            }
        }
    }

    if (showExactDialog && parseExactInput != null) {
        var draft by remember(selectedIndex) {
            mutableStateOf(formatValue(selectedIndex).removeSuffix("s"))
        }
        val parsed = parseExactInput(draft)
        AlertDialog(
            onDismissRequest = { showExactDialog = false },
            title = { Text("Set $label", fontFamily = ReticleFontFamily) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (label.equals("Frames", ignoreCase = true)) {
                            KeyboardType.Number
                        } else {
                            KeyboardType.Decimal
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = parsed != null,
                    onClick = {
                        parsed?.let { valid ->
                            val clamped = valid.coerceIn(minIndex, maxIndex)
                            physics.syncToIndex(clamped)
                            onCommitIndex(clamped)
                        }
                        showExactDialog = false
                    },
                ) {
                    Text("Set")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExactDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
