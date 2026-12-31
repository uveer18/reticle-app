package com.reticle.app.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.components.ReticleLogoLockup
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlinx.coroutines.delay

/**
 * `01 · Opening`:
 * Cold launch only. Holds centered mark + two lines for ~700 ms, dissolves and
 * blurs copy out over 180 ms, then interpolates the exact same mark & wordmark
 * into the header bounds over 360 ms (no duplicate logo). Reduced motion skips
 * directly home.
 */
@Composable
fun OpeningOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    staticPreview: Boolean = false,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val density = LocalDensity.current

    val copyAlpha = remember { Animatable(1f) }
    val morphProgress = remember { Animatable(0f) }
    val backdropAlpha = remember { Animatable(1f) }

    LaunchedEffect(staticPreview, motionEnabled) {
        if (staticPreview) return@LaunchedEffect
        if (!motionEnabled) {
            onFinished()
            return@LaunchedEffect
        }
        delay(700L)
        copyAlpha.animateTo(0f, tween(durationMillis = 180))
        morphProgress.animateTo(1f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
        backdropAlpha.animateTo(0f, tween(durationMillis = 120))
        onFinished()
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background.copy(alpha = backdropAlpha.value))
            .statusBarsPadding(),
    ) {
        val totalW = with(density) { maxWidth.toPx() }
        val totalH = with(density) { maxHeight.toPx() }

        // Target header top-left anchor (~24 dp gutter, ~18 dp top offset inside statusBarsPadding)
        val targetX = with(density) { 24.dp.toPx() }
        val targetY = with(density) { 16.dp.toPx() }

        // Starting centered anchor
        val startX = totalW * 0.5f - with(density) { 82.dp.toPx() }
        val startY = totalH * 0.44f - with(density) { 20.dp.toPx() }

        val p = morphProgress.value
        val curX = startX + (targetX - startX) * p
        val curY = startY + (targetY - startY) * p
        val curScale = 1.32f + (1.0f - 1.32f) * p

        Box(
            modifier = Modifier.graphicsLayer {
                translationX = curX
                translationY = curY
                scaleX = curScale
                scaleY = curScale
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
            },
        ) {
            ReticleLogoLockup(
                markSize = 28.dp,
                wordmarkSize = 23.sp,
                spacing = 8.dp,
            )
        }

        if (copyAlpha.value > 0.01f) {
            val blurDp = ((1f - copyAlpha.value) * 6f).dp
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(top = 74.dp, start = 32.dp, end = 32.dp)
                    .graphicsLayer { alpha = copyAlpha.value }
                    .then(if (blurDp > 0.1.dp) Modifier.blur(blurDp) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "An intervalometer for Sony α7 II.",
                    color = colors.secondaryInk,
                    fontFamily = ReticleFontFamily,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Set the rhythm. Capture the sequence.",
                    color = colors.secondaryInk,
                    fontFamily = ReticleFontFamily,
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
