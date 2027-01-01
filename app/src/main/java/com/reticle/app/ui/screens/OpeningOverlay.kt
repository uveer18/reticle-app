package com.reticle.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.reticle.app.ui.components.glassFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.components.ReticleLogoLockup
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Cold launch only. The mark lands at the same origin as the session header. */
@Composable
fun OpeningOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    staticPreview: Boolean = false,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val density = LocalDensity.current

    val reveal = remember { Animatable(if (staticPreview) 1f else 0f) }
    val copyAlpha = remember { Animatable(1f) }
    val morphProgress = remember { Animatable(0f) }
    val backdropAlpha = remember { Animatable(1f) }

    LaunchedEffect(staticPreview, motionEnabled) {
        if (staticPreview) return@LaunchedEffect
        if (!motionEnabled) {
            reveal.snapTo(1f)
            delay(1920L)
            onFinished()
            return@LaunchedEffect
        }
        reveal.animateTo(1f, tween(550))
        delay(1370L)
        copyAlpha.animateTo(0f, tween(durationMillis = 180))
        launch { backdropAlpha.animateTo(0f, tween(180)) }
        morphProgress.animateTo(1f, tween(620, easing = CubicBezierEasing(.55f, .06f, .17f, 1f)))
        onFinished()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture { awaitPointerEvent().changes.forEach { it.consume() } }
            }
            .background(colors.background.copy(alpha = backdropAlpha.value))
            .statusBarsPadding(),
    ) {
        val totalW = with(density) { maxWidth.toPx() }
        val totalH = with(density) { maxHeight.toPx() }

        val targetX = with(density) { 20.dp.toPx() }
        val targetY = with(density) { 19.5.dp.toPx() }

        // Starting centered anchor
        val startX = totalW * 0.5f - with(density) { 96.dp.toPx() }
        val startY = totalH * 0.44f - with(density) { 20.dp.toPx() }

        val p = morphProgress.value
        val curX = startX + (targetX - startX) * p
        val curY = startY + (targetY - startY) * p
        val curScale = 1f + (.4f + .25f * reveal.value) * (1f - p)

        Box(
            modifier = Modifier.graphicsLayer {
                alpha = reveal.value
                translationX = curX
                translationY = curY
                scaleX = curScale
                scaleY = curScale
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            }.glassFilter((8f * (1f - reveal.value)).dp).padding(end = 20.dp),
        ) {
            ReticleLogoLockup(
                markSize = 36.dp,
                wordmarkSize = 26.sp,
                spacing = 8.dp,
            )
        }

        if (copyAlpha.value > 0.01f) {
            val blurDp = ((1f - copyAlpha.value) * 6f).dp
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 74.dp, start = 32.dp, end = 32.dp)
                    .graphicsLayer { alpha = reveal.value * copyAlpha.value }
                    .then(if (blurDp > 0.1.dp) Modifier.glassFilter(blurDp) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "A wireless intervalometer.",
                    fontWeight = FontWeight(550),
                    color = colors.ink,
                    fontFamily = ReticleFontFamily,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Set the rhythm. Capture the sequence.",
                    color = colors.secondaryInk,
                    fontFamily = ReticleFontFamily,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
