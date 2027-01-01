package com.reticle.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Shared tap/focus border state replacing Android's default click darkening:
 * - Blurs in on press/focus
 * - Holds for 1,000 ms after tap release
 * - Blurs out smoothly after hold, or clears immediately when navigating to a new screen
 */
@Stable
internal class ControlFocus {
    var owner by mutableStateOf<Any?>(null)
    var bounds by mutableStateOf(Rect.Zero)
    var shape by mutableStateOf<Shape>(RoundedCornerShape(16.dp))
    var pressed by mutableStateOf(false)
    var holdEpoch by mutableIntStateOf(0)

    fun clearImmediate() {
        owner = null
        pressed = false
        holdEpoch++
    }
}

internal val LocalControlFocus = compositionLocalOf<ControlFocus?> { null }

/**
 * Observes press/hover/focus without consuming the pointer stream (safe on wheels & buttons).
 */
internal fun Modifier.controlFocus(
    shape: Shape = RoundedCornerShape(16.dp),
    enabled: Boolean = true,
) = composed {
    val focus = LocalControlFocus.current ?: return@composed this
    val token = remember { Any() }
    val isEnabled by rememberUpdatedState(enabled)
    var bounds by remember { mutableStateOf(Rect.Zero) }

    fun activate(isPressed: Boolean) {
        if (!isEnabled) return
        if (bounds.width <= 0f || bounds.height <= 0f) return
        focus.bounds = bounds
        focus.shape = shape
        focus.owner = token
        focus.pressed = isPressed
        focus.holdEpoch++
    }

    fun release() {
        if (focus.owner === token) {
            focus.pressed = false
            focus.holdEpoch++
        }
    }

    DisposableEffect(token) {
        onDispose {
            if (focus.owner === token) {
                focus.clearImmediate()
            }
        }
    }

    onGloballyPositioned {
        bounds = it.boundsInRoot()
        if (focus.owner === token) {
            focus.bounds = bounds
            focus.shape = shape
        }
    }
        .onFocusChanged { state ->
            if (state.hasFocus) activate(isPressed = false) else if (focus.owner === token) release()
        }
        .pointerInput(token, shape) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Press, PointerEventType.Enter -> activate(isPressed = true)
                        PointerEventType.Release, PointerEventType.Exit -> release()
                    }
                }
            }
        }
}

@Composable
internal fun FocusOutline(focus: ControlFocus) {
    val colors = LocalReticleColors.current
    val motion = LocalMotionEnabled.current
    val rect = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val alpha = remember { Animatable(0f) }
    val clarity = remember { Animatable(0f) }
    var trackedOwner by remember { mutableStateOf<Any?>(null) }

    val activeOwner = focus.owner
    val isPressed = focus.pressed
    val epoch = focus.holdEpoch

    LaunchedEffect(activeOwner, isPressed, epoch, motion) {
        if (activeOwner == null) {
            // New page/screen opened, popup closed, or target disposed: clear immediately.
            trackedOwner = null
            alpha.snapTo(0f)
            clarity.snapTo(0f)
            return@LaunchedEffect
        }
        val targetBounds = focus.bounds
        if (targetBounds.width <= 0f || targetBounds.height <= 0f) return@LaunchedEffect

        val switchedOwner = trackedOwner !== activeOwner
        trackedOwner = activeOwner

        if (alpha.value <= 0.02f || !switchedOwner) {
            rect.snapTo(targetBounds)
        } else {
            launch {
                rect.animateTo(
                    targetBounds,
                    tween(if (motion) 120 else 0, easing = CubicBezierEasing(.15f, .9f, .2f, 1f)),
                )
            }
        }

        // Fast blur-in entry
        val enterJob = launch {
            launch { alpha.animateTo(1f, tween(if (motion) 100 else 0, easing = CssEase)) }
            clarity.animateTo(1f, tween(if (motion) 130 else 0, easing = CssEase))
        }

        if (!isPressed) {
            enterJob.join()
            // Hold border for 1 second after tap release unless superseded or navigated away.
            delay(1_000L)
            // Brisk blur-out exit
            launch { clarity.animateTo(0f, tween(if (motion) 150 else 0, easing = CssEase)) }
            alpha.animateTo(0f, tween(if (motion) 140 else 0, easing = CssEase))
            if (focus.owner === activeOwner && !focus.pressed) {
                focus.owner = null
            }
        }
    }

    LaunchedEffect(focus.bounds) {
        val currentOwner = focus.owner
        if (currentOwner != null && currentOwner === trackedOwner && alpha.value > 0.02f && focus.bounds.width > 0f) {
            rect.snapTo(focus.bounds)
        }
    }

    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        if (focus.owner != null && alpha.value > 0.005f) {
            with(LocalDensity.current) {
                val r = rect.value
                val blurDp = (7f * (1f - clarity.value)).dp
                Box(
                    Modifier
                        .offset { IntOffset((r.left - origin.x).roundToInt(), (r.top - origin.y).roundToInt()) }
                        .size(r.width.toDp(), r.height.toDp())
                        .graphicsLayer { this.alpha = alpha.value }
                        .glassFilter(blurDp)
                        .border(
                            width = 1.25.dp,
                            color = colors.ink.copy(alpha = if (colors.isDark) 0.28f else 0.20f),
                            shape = focus.shape,
                        ),
                )
            }
        }
    }
}
