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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w * 0.5f
        val cy = h * 0.54f
        val rOuter = minOf(w, h) * 0.37f
        val rInner = rOuter * 0.45f
        val slitHalfAngleDeg = 5.5f

        // 6 symmetrical aperture blades (centers at 0, 60, 120, 180, 240, 300 degrees -> vertical symmetry)
        for (i in 0 until 6) {
            val baseAngleDeg = -90f + i * 60f
            val a1 = baseAngleDeg - 30f + slitHalfAngleDeg
            val a2 = baseAngleDeg + 30f - slitHalfAngleDeg
            // Slight iris-blade tangential twist on inner vertices
            val twistDeg = 10f
            val ia1 = a1 + twistDeg
            val ia2 = a2 + twistDeg

            val pOut1 = polarPoint(cx, cy, rOuter, a1)
            val pOutMid = polarPoint(cx, cy, rOuter * 1.04f, baseAngleDeg)
            val pOut2 = polarPoint(cx, cy, rOuter, a2)
            val pIn2 = polarPoint(cx, cy, rInner, ia2)
            val pIn1 = polarPoint(cx, cy, rInner, ia1)

            val bladePath = Path().apply {
                moveTo(pOut1.x, pOut1.y)
                quadraticTo(pOutMid.x, pOutMid.y, pOut2.x, pOut2.y)
                lineTo(pIn2.x, pIn2.y)
                lineTo(pIn1.x, pIn1.y)
                close()
            }
            drawPath(path = bladePath, color = inkColor)
        }

        // Two short alarm arcs (top-left and top-right, symmetrical around 12 o'clock)
        val arcRadius = rOuter * 1.24f
        val arcStroke = (minOf(w, h) * 0.068f).coerceAtLeast(1.4f)
        val arcTopLeft = Offset(cx - arcRadius, cy - arcRadius)
        val arcSize = Size(arcRadius * 2f, arcRadius * 2f)

        drawArc(
            color = inkColor,
            startAngle = 216f,
            sweepAngle = 26f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = arcStroke, cap = StrokeCap.Round),
        )
        drawArc(
            color = inkColor,
            startAngle = 298f,
            sweepAngle = 26f,
            useCenter = false,
            topLeft = arcTopLeft,
            size = arcSize,
            style = Stroke(width = arcStroke, cap = StrokeCap.Round),
        )

        // Tiny accent clock hands inside the aperture center
        val handStroke = (minOf(w, h) * 0.062f).coerceAtLeast(1.3f)
        val minuteTip = polarPoint(cx, cy, rInner * 0.78f, -90f)
        val hourTip = polarPoint(cx, cy, rInner * 0.58f, 34f)
        drawLine(
            color = accentColor,
            start = Offset(cx, cy),
            end = minuteTip,
            strokeWidth = handStroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = accentColor,
            start = Offset(cx, cy),
            end = hourTip,
            strokeWidth = handStroke,
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = accentColor,
            radius = handStroke * 0.65f,
            center = Offset(cx, cy),
        )
    }
}

/**
 * Lowercase `reticle` wordmark: weight ~430, horizontal scale 1.08, tracking -0.06em.
 */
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
        fontWeight = FontWeight(430),
        fontSize = fontSize,
        letterSpacing = (-0.06).em,
        maxLines = 1,
        modifier = modifier.graphicsLayer {
            scaleX = 1.08f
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
        val stroke = (this.size.minDimension * 0.085f).coerceAtLeast(1.6f)
        val knobRadius = this.size.minDimension * 0.145f
        val startX = knobRadius + stroke
        val endX = this.size.width - knobRadius - stroke
        val topY = this.size.height * 0.30f
        val bottomY = this.size.height * 0.70f

        drawLine(
            color = color,
            start = Offset(startX - knobRadius * 0.6f, topY),
            end = Offset(endX + knobRadius * 0.6f, topY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(startX - knobRadius * 0.6f, bottomY),
            end = Offset(endX + knobRadius * 0.6f, bottomY),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )

        val topX = startX + (endX - startX) * (0.72f - 0.44f * openFraction)
        val bottomX = startX + endX - topX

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

private fun polarPoint(cx: Float, cy: Float, radius: Float, angleDeg: Float): Offset {
    val rad = angleDeg * (PI / 180.0)
    return Offset(
        x = cx + (radius * cos(rad)).toFloat(),
        y = cy + (radius * sin(rad)).toFloat(),
    )
}
