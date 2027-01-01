package com.reticle.app.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.Shader
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.remember

/** Apply the prototype's filter to an isolated layer. CSS blur specifies sigma,
 * while Android RenderEffect takes a Skia blur radius. */
internal fun Modifier.glassFilter(sigma: Dp, saturation: Float = 1f) =
    composed {
        val pixels = with(LocalDensity.current) { sigma.toPx() }
        val effect = remember(pixels, saturation) {
            if (pixels <= 0f) return@remember null
            val radius = ((pixels - .5f) / .57735f).coerceAtLeast(.01f)
            val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            val filter = if (saturation == 1f) blur else {
                val matrix = ColorMatrix().apply { setSaturation(saturation) }
                RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(matrix), blur)
            }
            filter.asComposeRenderEffect()
        }
        graphicsLayer { renderEffect = effect }
    }
