package com.reticle.app.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.model.CaptureMode
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlinx.coroutines.delay

/**
 * Pure monotonic hand-phase math exposed for unit tests and consistent dial rendering.
 */
object DialPhaseMath {
    fun remainingMs(deadlineMs: Long?, nowMs: Long): Long {
        if (deadlineMs == null) return 0L
        return (deadlineMs - nowMs).coerceAtLeast(0L)
    }

    fun intervalPhase(deadlineMs: Long?, nowMs: Long, intervalMs: Long): Float {
        if (deadlineMs == null || intervalMs <= 0L) return 0f
        val leftMs = remainingMs(deadlineMs, nowMs)
        return 1f - (leftMs.toFloat() / intervalMs.toFloat()).coerceIn(0f, 1f)
    }

    fun handAngleDegrees(phase: Float): Float = -90f + 360f * phase.coerceIn(0f, 1f)

    fun progressSweepDegrees(finalized: Int, target: Int): Float {
        val safeTarget = target.coerceAtLeast(1)
        return 360f * (finalized.toFloat() / safeTarget.toFloat()).coerceIn(0f, 1f)
    }

    fun formatCountdownSeconds(remainingMs: Long): String {
        val tenths = (remainingMs.coerceAtLeast(0L) / 100L)
        val whole = tenths / 10L
        val frac = tenths % 10L
        return "$whole.${frac}s"
    }
}

/**
 * Signature Reticle circular progress & interval-phase dial (`08`, `11`–`21`, `28`).
 *
 * - 60 radial ticks with 12 longer major marks starting clockwise from 12 o'clock
 * - Restrained stippled dot matrix behind the dial ring
 * - Accent sweep arc tracks finalized logical frames (ACK + FAIL + AMBIGUOUS)
 * - Inner circular dial disk with soft circular drop shadow whose perimeter touches the red hand
 * - Thin accent hand with black tip (light) / white tip (dark), zero glow or halo
 * - Per-digit blurred transition so only changed digits animate (e.g. 23 -> 24 blurs only 3 -> 4)
 * - Small `FRAMES` label above the count matching `08.png`
 */
@Composable
fun ProgressDial(
    finalizedFrames: Int,
    targetFrames: Int,
    statusLabel: String,
    mode: CaptureMode,
    isRunning: Boolean,
    intervalSeconds: Double?,
    nextSlotDeadlineElapsedMs: Long?,
    modifier: Modifier = Modifier,
    diameter: Dp = 288.dp,
    showCountdown: Boolean = true,
    sessionVisible: Boolean = isRunning,
    staticHandPhaseOverride: Float? = null,
    nowProvider: () -> Long = {
        try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            System.nanoTime() / 1_000_000L
        }
    },
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current

    val intervalMs = ((intervalSeconds ?: 0.0) * 1000.0).toLong()
    val shouldInterpolate = staticHandPhaseOverride == null &&
        isRunning &&
        mode == CaptureMode.INTERVAL &&
        nextSlotDeadlineElapsedMs != null &&
        intervalMs > 0L

    // Tightly scoped frame ticker so only ProgressDial redraws during active interval countdown.
    var liveNowMs by remember(nextSlotDeadlineElapsedMs, isRunning) { mutableLongStateOf(nowProvider()) }

    LaunchedEffect(shouldInterpolate, nextSlotDeadlineElapsedMs, motionEnabled) {
        if (!shouldInterpolate) return@LaunchedEffect
        val deadline = nextSlotDeadlineElapsedMs ?: return@LaunchedEffect
        while (true) {
            if (motionEnabled) {
                withFrameNanos {
                    liveNowMs = nowProvider()
                }
            } else {
                liveNowMs = nowProvider()
                if (liveNowMs >= deadline) break
                delay(100L)
            }
            if (liveNowMs >= deadline) {
                // Clamp at 0.0s until the engine emits a new authoritative snapshot.
                break
            }
        }
    }

    val sweep by animateFloatAsState(
        DialPhaseMath.progressSweepDegrees(finalizedFrames, targetFrames),
        tween(if (motionEnabled) 500 else 0, easing = CssEase),
        label = "Finalized sweep",
    )
    val remaining by remember(nextSlotDeadlineElapsedMs, isRunning, showCountdown) {
        derivedStateOf {
            val ms = DialPhaseMath.remainingMs(nextSlotDeadlineElapsedMs, liveNowMs)
            if (showCountdown) ms / 100 else ms.coerceAtMost(1)
        }
    }
    val status = when {
        !shouldInterpolate -> statusLabel
        remaining == 0L -> "0.0s · Waiting"
        showCountdown -> DialPhaseMath.formatCountdownSeconds(remaining * 100)
        else -> statusLabel
    }

    BoxWithConstraints(modifier.fillMaxWidth().clipToBounds(), contentAlignment = Alignment.Center) {
        val gap = if (maxHeight < 310.dp) 8.dp else 20.dp
        val face = minOf(diameter, maxWidth * .76f, maxHeight - gap - 28.dp).coerceAtLeast(0.dp)

        // Subtle radial dot matrix behind the dial ring only.
        if (face >= 96.dp) {
            Canvas(Modifier.matchParentSize()) {
                drawDotField(colors.dialDot, size, center, 0f)
            }
        }

        Column(Modifier.offset(y = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (face >= 96.dp) {
                // Inner circular dial diameter = 0.78f * face (radius = 117 * k in 300-unit dial coords).
                // The red hand runs from 5 * k inward to 33 * k (150 - 33 = 117 * k), touching the inner dial rim.
                val innerDialSize = face * 0.78f
                Box(Modifier.size(face), contentAlignment = Alignment.Center) {
                    // 1. Outer track ring + 60 ticks (12 major)
                    Canvas(Modifier.matchParentSize()) {
                        val k = size.width / 300f
                        drawCircle(colors.dialRing, 145f * k, style = Stroke(3f * k))
                        repeat(60) { tick ->
                            val major = tick % 5 == 0
                            rotate(tick * 6f) {
                                drawLine(
                                    color = if (major) colors.dialMajorTick else colors.dialMinorTick,
                                    start = Offset(center.x, 15f * k),
                                    end = Offset(center.x, (if (major) 28f else 21f) * k),
                                    strokeWidth = (if (major) 1.5f else 1f) * k,
                                )
                            }
                        }
                    }

                    // 2. Soft circular drop shadow under the inner circular dial (matches 08.png / 28.png)
                    Canvas(Modifier.matchParentSize()) {
                        val k = size.width / 300f
                        val innerRadius = 117f * k
                        val shadowSpread = 16f * k
                        val shadowRadius = innerRadius + shadowSpread
                        val shadowCenter = center + Offset(0f, 3.5f * k)
                        val peakAlpha = if (colors.isDark) 0.52f else 0.12f
                        val midAlpha = if (colors.isDark) 0.22f else 0.045f
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to Color.Black.copy(alpha = peakAlpha),
                                (innerRadius / shadowRadius) to Color.Black.copy(alpha = peakAlpha),
                                ((innerRadius + shadowSpread * 0.45f) / shadowRadius) to Color.Black.copy(alpha = midAlpha),
                                1f to Color.Transparent,
                                center = shadowCenter,
                                radius = shadowRadius,
                            ),
                            radius = shadowRadius,
                            center = shadowCenter,
                        )
                    }

                    // 3. Red progress arc + thin red hand touching the inner circular dial perimeter
                    Canvas(Modifier.matchParentSize()) {
                        val k = size.width / 300f
                        if (sweep > 0f) {
                            drawArc(
                                color = colors.accent,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = Offset(5f * k, 5f * k),
                                size = Size(290f * k, 290f * k),
                                style = Stroke(3.5f * k, cap = StrokeCap.Round),
                            )
                        }
                        val showHand = shouldInterpolate || staticHandPhaseOverride != null || mode == CaptureMode.INTERVAL
                        if (showHand) {
                            val phase = when {
                                staticHandPhaseOverride != null -> staticHandPhaseOverride.coerceIn(0f, 1f)
                                shouldInterpolate -> DialPhaseMath.intervalPhase(
                                    nextSlotDeadlineElapsedMs,
                                    liveNowMs,
                                    intervalMs,
                                )
                                else -> 0f
                            }
                            rotate(360f * phase) {
                                // Extends from outer rim (5*k) to exact inner circular dial perimeter (33*k -> radius 117*k)
                                drawLine(
                                    color = colors.accent,
                                    start = Offset(center.x, 9f * k),
                                    end = Offset(center.x, 33f * k),
                                    strokeWidth = 2.4f * k,
                                    cap = StrokeCap.Butt,
                                )
                                drawCircle(colors.ink, 4.5f * k, Offset(center.x, 5f * k))
                            }
                        }
                    }

                    // 4. Inner circular dial surface (translucent frosted disk matching 08.png & 28.png)
                    Box(
                        Modifier
                            .size(innerDialSize)
                            .clip(CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.matchParentSize()) {
                            drawCircle(
                                color = if (colors.isDark) {
                                    Color(0xFF0E0E0E).copy(alpha = 0.94f)
                                } else {
                                    Color.White.copy(alpha = 0.96f)
                                },
                            )
                            drawCircle(
                                brush = Brush.verticalGradient(
                                    listOf(
                                        if (colors.isDark) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.95f),
                                        Color.Transparent,
                                        if (colors.isDark) Color.Black.copy(alpha = 0.35f) else Color.Black.copy(alpha = 0.055f),
                                    ),
                                ),
                                radius = size.minDimension / 2f - 0.5.dp.toPx(),
                                style = Stroke(1.dp.toPx()),
                            )
                        }

                        // 5. Center readout: small FRAMES label above per-digit count, then "of N"
                        val scale = minOf(1f, face.value / (248f * LocalDensity.current.fontScale))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "FRAMES",
                                color = colors.secondaryInk,
                                fontFamily = ReticleFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = (10f * scale).sp,
                                lineHeight = (13f * scale).sp,
                                letterSpacing = (2.1f * scale).sp,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height((4f * scale).dp))

                            PerDigitFrameCounter(
                                count = finalizedFrames,
                                scale = scale,
                                motionEnabled = motionEnabled,
                                inkColor = colors.ink,
                            )

                            Spacer(Modifier.height((3f * scale).dp))
                            Text(
                                text = "of $targetFrames",
                                color = colors.secondaryInk,
                                fontFamily = ReticleFontFamily,
                                fontSize = (17f * scale).sp,
                                lineHeight = (22f * scale).sp,
                                letterSpacing = (-0.3f * scale).sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(gap))
            } else {
                Text("$finalizedFrames / $targetFrames", fontFamily = ReticleFontFamily, color = colors.ink)
            }
            Text(
                text = status,
                color = if (isRunning) colors.accent else colors.ink,
                fontFamily = ReticleFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                letterSpacing = (-.3).sp,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Renders [count] as individual place-value digit slots keyed from the right (ones = 0, tens = 1, ...),
 * so incrementing `23 -> 24` blurs and transitions ONLY `3 -> 4` while `2` remains stationary and sharp.
 * Exposes the full number string in semantics so TalkBack and UI tests read `"24"` as a single value.
 */
@Composable
private fun PerDigitFrameCounter(
    count: Int,
    scale: Float,
    motionEnabled: Boolean,
    inkColor: Color,
) {
    val digits = count.toString()
    val font = (
        when {
            digits.length >= 4 -> 50f
            digits.length == 3 -> 64f
            else -> 78f
        }
        ) * scale
    val slotHeight = with(LocalDensity.current) { (font * 1.02f).sp.toDp() }
    val animDuration = if (motionEnabled) 240 else 0

    Row(
        modifier = Modifier
            .height(slotHeight)
            .wrapContentHeight(unbounded = true)
            .clearAndSetSemantics {
                text = AnnotatedString(digits)
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        for (i in digits.indices) {
            val placeFromRight = digits.length - 1 - i
            val ch = digits[i]
            key(placeFromRight) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        (
                            fadeIn(tween(animDuration, easing = CssEase), initialAlpha = 0.1f) +
                                slideInVertically(tween(animDuration, easing = CssEase)) { (it * 0.08f).toInt() }
                            ) togetherWith (
                            fadeOut(tween(animDuration / 2)) +
                                slideOutVertically(tween(animDuration / 2)) { -(it * 0.08f).toInt() }
                            )
                    },
                    label = "Digit place $placeFromRight",
                ) { digit ->
                    val blur by transition.animateFloat(
                        transitionSpec = { tween(animDuration, easing = CssEase) },
                        label = "Digit blur $placeFromRight",
                    ) { state ->
                        if (state == EnterExitState.Visible) 0f else 5.5f
                    }
                    Text(
                        text = digit.toString(),
                        modifier = Modifier.glassFilter(blur.dp),
                        color = inkColor,
                        fontFamily = ReticleFontFamily,
                        fontSize = font.sp,
                        lineHeight = font.sp,
                        letterSpacing = (-2.2f * scale).sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

internal val CssEase = CubicBezierEasing(.25f, .1f, .25f, 1f)

// The same 13 dp tile lattice is sampled in screen coordinates behind the dial.
private fun DrawScope.drawDotField(color: Color, field: Size, origin: Offset, lensRadius: Float) {
    val pitch = 13.dp.toPx()
    val nx = (field.width / (2 * pitch)).toInt()
    val ny = (field.height / (2 * pitch)).toInt()
    for (i in -nx..nx) for (j in -ny..ny) {
        val delta = Offset(i * pitch, j * pitch + 3.dp.toPx())
        val r = Offset(delta.x / field.width, delta.y / field.height).getDistance() * 1.4142f
        val mask = when {
            r < .15f -> 1f
            r < .63f -> 1f - .267f * (r - .15f) / .48f
            else -> (.733f * (.92f - r) / .29f).coerceAtLeast(0f)
        }
        var p = origin + delta
        if (lensRadius > 0f) {
            val local = p - center
            val ratio = local.getDistance() / lensRadius
            if (ratio > 1.05f) continue
            p = center + local * (1f + .08f * (1f - ratio * ratio))
        }
        drawCircle(color, .95.dp.toPx(), p, alpha = mask)
    }
}
