package com.reticle.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.theme.LocalHapticsEnabled
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
 * - Interval: 0.1s..3600.0s in 0.1s (100 ms) increments (natively supported by Python CaptureScheduler float interval_s > 0)
 */
object WheelSpecs {
    const val MIN_FRAMES = 1
    const val MAX_FRAMES = 9999

    // Interval stored in tenths of a second (5 = 0.5s, 50 = 5.0s, 36000 = 3600.0s)
    const val MIN_INTERVAL_TENTHS = 1
    const val MAX_INTERVAL_TENTHS = 36000

    fun parseIntervalTenths(raw: String): Int? {
        val parts = raw.trim().replace(',', '.').split('.')
        if (parts.size > 2 || parts.any { part -> part.any { !it.isDigit() } }) return null
        val whole = parts.first().ifEmpty { "0" }.toIntOrNull()?.takeIf { it <= 3600 } ?: return null
        val fraction = parts.getOrNull(1).orEmpty().trimEnd('0')
        if (fraction.length > 1) return null
        return (whole * 10 + (fraction.toIntOrNull() ?: 0)).takeIf { it in MIN_INTERVAL_TENTHS..MAX_INTERVAL_TENTHS }
    }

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
 * - Adjustable TalkBack actions, keyboard Up/Down stepping, and long-press / action exact entry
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
    literalOptions: Boolean = false,
    forcePreviewVisibleForScreenshot: Boolean = false,
    onEditorVisibilityChange: (Boolean) -> Unit = {},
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
        if (moving) {
            moving = false
            onMovingChange(false)
        }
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
                // A new gesture may already own the wheel when an old fling is cancelled.
                if (isActive) {
                    moving = false
                    onMovingChange(false)
                }
            }
        }
    }

    DisposableEffect(enabled) {
        onDispose { cancelOngoingSettle() }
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
                            cancelOngoingSettle()
                            showExactDialog = true
                            true
                        },
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .testTag("wheel_$wheelId")
            .widthIn(min = 84.dp, max = if (literalOptions) 420.dp else 110.dp)
            .height(144.dp).clipToBounds()
            .controlFocus()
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
            .focusable(enabled = enabled)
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
                            physics.syncToIndex(physics.selectedIndex)
                            onCommitIndex(physics.selectedIndex)
                        }
                        onActivate(wheelId)
                        tryAwaitRelease()
                    },
                    onTap = { point ->
                        // Tap the number for the prototype editor. The label and
                        // neighbour slots remain available for a quick wheel preview.
                        if (parseExactInput != null && point.y - size.height / 2f in -14.dp.toPx()..34.dp.toPx()) {
                            showExactDialog = true
                        }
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
                if (enabled) {
                    progressBarRangeInfo = ProgressBarRangeInfo(currentIdx.toFloat(), minIndex.toFloat()..maxIndex.toFloat(),
                        (maxIndex - minIndex - 1).coerceAtLeast(0))
                    setProgress { requested ->
                        val index = requested.roundToInt().coerceIn(minIndex, maxIndex)
                        if (index == currentIdx) return@setProgress false
                        cancelOngoingSettle()
                        onActivate(wheelId)
                        physics.syncToIndex(index)
                        triggerDetentHaptic()
                        onCommitIndex(index)
                        true
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val inset = if (maxWidth < 96.dp) 7.dp else 13.dp
        val padded = Modifier.padding(start = inset)
        Text(label.uppercase(), padded.graphicsLayer { translationY = -25.dp.toPx() },
            color = colors.secondaryInk, fontFamily = ReticleFontFamily, fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 1.15.sp, maxLines = 1)
        // Draw both sides of a detent crossing in one clipped slot. The item
        // positions are continuous even as the nearest integer index changes.
        val slotWidth = maxWidth.value
        Box(padded.fillMaxWidth().height(48.dp).graphicsLayer { translationY = 10.dp.toPx() }
            .clipToBounds(), contentAlignment = Alignment.CenterStart) {
            for (delta in -1..1) {
                val distance = delta - fractionalOffset
                if (abs(distance) >= 1f || currentIdx + delta !in minIndex..maxIndex) continue
                if (delta != 0 && (!motionEnabled || inactiveDisplayText != null)) continue
                val formatted = if (delta == 0) activeFormatted else formatValue(currentIdx + delta)
                val unit = !literalOptions && formatted.endsWith("s")
                val number = if (literalOptions) formatted else formatted.removeSuffix("s").removeSuffix(".0")
                val font = minOf(if (number.length >= 4 && !literalOptions) 25f else 41f,
                    (slotWidth - inset.value - if (unit) 15f else 0f) /
                        ((if (literalOptions) .70f else .62f) * number.length.coerceAtLeast(1) * density.fontScale), 44f / density.fontScale).coerceAtLeast(1f)
                val value = buildAnnotatedString {
                    append(number)
                    if (unit) withStyle(SpanStyle(fontSize = minOf(19f, font * .7f).sp, letterSpacing = (-.4).sp)) {
                        append(" s")
                    }
                }
                val tag = if (delta == 0) Modifier.testTag("wheel_${wheelId}_value")
                    else Modifier.clearAndSetSemantics { }
                Text(value, tag.graphicsLayer {
                    translationY = if (motionEnabled) distance * 44.dp.toPx() else 0f
                    rotationX = if (motionEnabled) -distance * 55f else 0f
                    alpha = if (motionEnabled) 1f - abs(distance) * .85f else 1f
                }, color = colors.ink, fontFamily = ReticleFontFamily, fontSize = font.sp, lineHeight = font.sp,
                    fontWeight = FontWeight(430), letterSpacing = if (literalOptions) (-.035f * font).sp else (-2).sp, maxLines = 1,
                    style = TextStyle(fontFeatureSettings = "tnum"))
            }
        }
        if (inactiveDisplayText == null && neighbourAlpha > .005f) {
            val wheelHeight = maxHeight
            for (direction in listOf(-1, 1)) {
                val index = (if (direction < 0) prevIdx else nextIdx) ?: continue
                val slot = if (direction < 0) "prev" else "next"
                Text(formatValue(index), padded.testTag("wheel_${wheelId}_$slot").graphicsLayer {
                    translationY = direction * (minOf(53.dp.toPx(), wheelHeight.toPx() / 2 - 12.dp.toPx())) -
                        fractionalOffset * stepPx * .28f
                    rotationX = if (motionEnabled) -direction * 26f else 0f
                }, color = colors.ink.copy(alpha = neighbourAlpha), fontFamily = ReticleFontFamily,
                    fontSize = 16.sp, style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1)
            }
        }
    }

    if (showExactDialog && parseExactInput != null && enabled) {
        DisposableEffect(Unit) {
            onEditorVisibilityChange(true)
            onDispose { onEditorVisibilityChange(false) }
        }
        WheelEntrySheet(wheelId, label, selectedIndex, minIndex, maxIndex, formatValue, parseExactInput,
            dismiss = { showExactDialog = false },
            submit = { index ->
                cancelOngoingSettle()
                physics.syncToIndex(index)
                onCommitIndex(index)
                showExactDialog = false
            })
    }
}

@Composable
private fun WheelEntrySheet(
    wheelId: String,
    label: String,
    selected: Int,
    min: Int,
    max: Int,
    format: (Int) -> String,
    parse: (String) -> Int?,
    dismiss: () -> Unit,
    submit: (Int) -> Unit,
) {
    val colors = LocalReticleColors.current
    val interval = wheelId == "interval"
    fun display(index: Int) = format(index).removeSuffix("s").removeSuffix(".0")
    var draft by remember(selected) { mutableStateOf(display(selected)) }
    val parsed = parse(draft)?.takeIf { it in min..max }
    val upper = maxOf(if (interval) 1200 else 240, selected).coerceAtMost(max)
    val span = (upper - min).coerceAtLeast(1)
    val motion = LocalMotionEnabled.current
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window) {
            window?.setDimAmount(34f / 255)
            onDispose { }
        }
        val reveal = remember { Animatable(if (motion) 0f else 1f) }
        LaunchedEffect(Unit) {
            if (motion) reveal.animateTo(1f, tween(350, easing = CubicBezierEasing(.2f, .8f, .2f, 1f)))
        }
        Box(Modifier.fillMaxSize().padding(WindowInsets.ime.asPaddingValues()), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { dismiss() } })
            Column(Modifier.fillMaxWidth().graphicsLayer {
                alpha = reveal.value
                translationY = 60.dp.toPx() * (1f - reveal.value)
            }.background(colors.background, RoundedCornerShape(topStart = 25.dp, topEnd = 25.dp))
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 35.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (interval) "Interval in seconds" else label, Modifier.weight(1f), color = colors.ink,
                        fontFamily = ReticleFontFamily, fontSize = 20.sp, fontWeight = FontWeight(550))
                    Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = dismiss)
                        .semantics { contentDescription = "Close editor" }, contentAlignment = Alignment.Center) {
                        Text("×", color = colors.ink, fontSize = 25.sp)
                    }
                }
                BasicTextField(value = draft, onValueChange = { draft = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp)
                        .semantics { contentDescription = "Exact $label" },
                    textStyle = TextStyle(color = if (parsed == null) colors.accent else colors.ink,
                        fontFamily = ReticleFontFamily, fontSize = 48.sp, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(colors.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = if (interval) KeyboardType.Decimal else KeyboardType.Number))
                ReticleHorizontalSlider(
                    value = ((parsed ?: selected) - min).toFloat() / span,
                    onValueChange = { draft = display((min + it * span).roundToInt().coerceIn(min, max)) },
                    contentDescriptionText = "$label range",
                )
                Spacer(Modifier.height(17.dp))
                Box(Modifier.fillMaxWidth().height(54.dp)
                    .background(colors.ink.copy(if (parsed != null) 1f else .3f), RoundedCornerShape(28.dp))
                    .clickable(enabled = parsed != null, role = Role.Button) { parsed?.let(submit) },
                    contentAlignment = Alignment.Center) {
                    Text("Done", color = colors.background, fontSize = 15.sp, fontWeight = FontWeight(550))
                }
            }
        }
    }
}
