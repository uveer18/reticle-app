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
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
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
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class ControlFocus {
    var owner by mutableStateOf<Any?>(null)
    var bounds by mutableStateOf(Rect.Zero)
}

internal val LocalControlFocus = compositionLocalOf<ControlFocus?> { null }

// Observe without consuming the pointer stream owned by the mechanical wheels.
internal fun Modifier.controlFocus() = composed {
    val focus = LocalControlFocus.current ?: return@composed this
    val token = remember { Any() }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    fun show(active: Boolean) {
        if (active) {
            focus.bounds = bounds
            focus.owner = token
        } else if (focus.owner === token) focus.owner = null
    }
    DisposableEffect(token) { onDispose { show(false) } }
    onGloballyPositioned {
        bounds = it.boundsInRoot()
        if (focus.owner === token) focus.bounds = bounds
    }.onFocusChanged { show(it.hasFocus) }.pointerInput(token) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Press, PointerEventType.Enter -> show(true)
                    PointerEventType.Exit, PointerEventType.Release -> show(false)
                }
            }
        }
    }
}

@Composable
internal fun FocusOutline(focus: ControlFocus) {
    val rect = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val alpha = remember { Animatable(0f) }
    val clarity = remember { Animatable(0f) }
    val motion = LocalMotionEnabled.current
    val visible = focus.owner != null
    LaunchedEffect(visible, focus.bounds, motion) {
        if (visible) {
            if (alpha.value == 0f) rect.snapTo(focus.bounds)
            launch { alpha.animateTo(1f, tween(if (motion) 230 else 0, easing = CssEase)) }
            launch { clarity.animateTo(1f, tween(if (motion) 280 else 0, easing = CssEase)) }
            rect.animateTo(focus.bounds, tween(if (motion) 340 else 0, easing = CubicBezierEasing(.22f,.8f,.2f,1f)))
        } else {
            if (motion) delay(160)
            launch { clarity.animateTo(0f, tween(if (motion) 280 else 0, easing = CssEase)) }
            alpha.animateTo(0f, tween(if (motion) 230 else 0, easing = CssEase))
        }
    }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(Modifier.onGloballyPositioned { origin = it.boundsInRoot().topLeft }) {
        if (alpha.value > 0f) with(LocalDensity.current) {
            val r = rect.value
            Box(Modifier.offset { IntOffset((r.left-origin.x).roundToInt(), (r.top-origin.y).roundToInt()) }
                .size(r.width.toDp(), r.height.toDp()).graphicsLayer { this.alpha = alpha.value }
                .glassFilter((6 * (1 - clarity.value)).dp)
                .border(1.dp, LocalReticleColors.current.ink.copy(.15f), RoundedCornerShape(16.dp)))
        }
    }
}
