package com.reticle.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily

/**
 * Vector Reticle brand mark:
 * - Six balanced aperture blades with strict vertical symmetry
 * - Two short curved alarm arcs at upper-left and upper-right
 * - Tiny accent clock hands inside the central aperture
 */
@Composable
fun ReticleMark(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    inkColor: Color = LocalReticleColors.current.ink,
    accentColor: Color = LocalReticleColors.current.accent,
) {
    val background = LocalReticleColors.current.background
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 64f
        scale(unit, unit, Offset.Zero) {
            drawPath(Path().apply {
                moveTo(10f, 13f)
                quadraticTo(13f, 8f, 19f, 6f)
                moveTo(45f, 6f)
                quadraticTo(51f, 8f, 54f, 13f)
            }, inkColor, style = Stroke(3.2f, cap = StrokeCap.Round))
            translate(32f, 34f) {
                val blade = Path().apply {
                    arcTo(Rect(-23f, -23f, 23f, 23f), -120f, 60f, true)
                    lineTo(5.5f, -9.53f)
                    lineTo(-5.5f, -9.53f)
                    close()
                }
                repeat(6) {
                    rotate(it * 60f, Offset.Zero) {
                        drawPath(blade, inkColor)
                        drawPath(blade, background, style = Stroke(1.15f, join = StrokeJoin.Round))
                    }
                }
                drawPath(Path().apply {
                    moveTo(0f, -7f)
                    lineTo(0f, 0f)
                    lineTo(5f, 3f)
                }, accentColor, style = Stroke(3.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
fun ReticleWordmark(
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 24.sp,
    color: Color = LocalReticleColors.current.ink,
) {
    Text(
        text = "reticle",
        color = color,
        fontFamily = ReticleFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = with(LocalDensity.current) { fontSize.value.dp.toSp() },
        letterSpacing = with(LocalDensity.current) { (-2.4).dp.toSp() },
        maxLines = 1,
        modifier = modifier.graphicsLayer {
            transformOrigin = TransformOrigin(0f, .5f)
            scaleX = 1.18f
        },
    )
}

@Composable
fun ReticleLogoLockup(
    modifier: Modifier = Modifier,
    markSize: Dp = 28.dp,
    wordmarkSize: TextUnit = 24.sp,
    spacing: Dp = 8.dp,
    inkColor: Color = LocalReticleColors.current.ink,
    accentColor: Color = LocalReticleColors.current.accent,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing),
    ) {
        ReticleMark(size = markSize, inkColor = inkColor, accentColor = accentColor)
        ReticleWordmark(fontSize = wordmarkSize, color = inkColor)
    }
}

/**
 * Animated two-rail settings glyph: small circles travel horizontally in opposite
 * directions when opening Settings and reverse cleanly on Back.
 */
@Composable
fun SettingsSliderGlyph(
    settingsOpen: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    color: Color = LocalReticleColors.current.ink,
    backgroundColor: Color = LocalReticleColors.current.background,
) {
    val motionEnabled = LocalMotionEnabled.current
    val openFraction by animateFloatAsState(
        targetValue = if (settingsOpen) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 210 else 0),
        label = "settings glyph",
    )

    Canvas(modifier = modifier.size(size)) {
        val stroke = (this.size.minDimension * (1.7f / 24)).coerceAtLeast(1.6f)
        val knobRadius = this.size.minDimension * (2.7f / 24)
        val startX = this.size.width * .125f
        val endX = this.size.width - startX
        val topY = this.size.height * 0.30f
        val bottomY = this.size.height * 0.70f

        drawLine(
            color = color,
            start = Offset(startX, topY),
            end = Offset(endX, topY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(startX, bottomY),
            end = Offset(endX, bottomY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        val topX = this.size.width * (10f + 5f * openFraction) / 24f
        val bottomX = this.size.width * (15f - 5f * openFraction) / 24f

        drawCircle(color = backgroundColor, radius = knobRadius, center = Offset(topX, topY))
        drawCircle(
            color = color,
            radius = knobRadius,
            center = Offset(topX, topY),
            style = Stroke(width = stroke),
        )

        drawCircle(color = backgroundColor, radius = knobRadius, center = Offset(bottomX, bottomY))
        drawCircle(
            color = color,
            radius = knobRadius,
            center = Offset(bottomX, bottomY),
            style = Stroke(width = stroke),
        )
    }
}
