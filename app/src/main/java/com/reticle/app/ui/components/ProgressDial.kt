package com.reticle.app.ui.components

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.model.CaptureMode
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
 * - Restrained stippled dot matrix behind the dial ring only
 * - Accent sweep arc tracks finalized logical frames (ACK + FAIL + AMBIGUOUS)
 * - Translucent circular glass center disk (refraction/frost strictly inside glass)
 * - Thin accent hand with black tip (light) / white tip (dark), zero glow or halo
 * - Smooth monotonic hand interpolation strictly while a valid interval deadline exists;
 *   clamps at `0.0s · Waiting` without advancing counts or issuing UI retries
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
    diameter: Dp = 292.dp,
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

    val targetSweep = DialPhaseMath.progressSweepDegrees(finalizedFrames, targetFrames)
    val animatedSweep by animateFloatAsState(
        targetValue = targetSweep,
        animationSpec = tween(durationMillis = if (motionEnabled) 220 else 0),
        label = "dial progress sweep",
    )

    val phase = when {
        staticHandPhaseOverride != null -> staticHandPhaseOverride.coerceIn(0f, 1f)
        shouldInterpolate -> DialPhaseMath.intervalPhase(nextSlotDeadlineElapsedMs, liveNowMs, intervalMs)
        else -> 0f
    }

    val resolvedStatusText = when {
        staticHandPhaseOverride != null -> statusLabel
        shouldInterpolate -> {
            val leftMs = DialPhaseMath.remainingMs(nextSlotDeadlineElapsedMs, liveNowMs)
            if (leftMs == 0L) {
                "0.0s · Waiting"
            } else {
                DialPhaseMath.formatCountdownSeconds(leftMs)
            }
        }
        else -> statusLabel
    }

    val handAngleDeg = DialPhaseMath.handAngleDegrees(phase)

    Box(
        modifier = modifier
            .size(diameter)
            .semantics(mergeDescendants = true) {
                contentDescription = "Frames $finalizedFrames of $targetFrames, $resolvedStatusText"
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(diameter)) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f
            val outerR = minOf(w, h) * 0.455f
            val glassR = outerR * (114f / 146f)

            // 1. Restrained radial dot texture behind the dial ring only
            val dotRingRadii = floatArrayOf(outerR * 0.84f, outerR * 0.92f, outerR * 1.00f, outerR * 1.07f)
            val dotAlphas = floatArrayOf(0.55f, 0.85f, 0.65f, 0.30f)
            val dotCounts = intArrayOf(48, 60, 60, 72)
            val dotRadius = (outerR * 0.0085f).coerceAtLeast(1.0f)
            for (ringIdx in dotRingRadii.indices) {
                val r = dotRingRadii[ringIdx]
                val count = dotCounts[ringIdx]
                val c = colors.dialDot.copy(alpha = colors.dialDot.alpha * dotAlphas[ringIdx])
                for (j in 0 until count) {
                    val rad = (j * (360.0 / count)) * (PI / 180.0)
                    drawCircle(
                        color = c,
                        radius = dotRadius,
                        center = Offset(cx + (r * cos(rad)).toFloat(), cy + (r * sin(rad)).toFloat()),
                    )
                }
            }

            // 2. Outer bezel track
            val trackStroke = (outerR * 0.015f).coerceAtLeast(1.6f)
            drawCircle(
                color = colors.dialRing,
                radius = outerR,
                center = Offset(cx, cy),
                style = Stroke(width = trackStroke),
            )

            // 3. 60 ticks with 12 longer major marks (clockwise from 12 o'clock)
            val tickOuter = outerR * 0.962f
            val majorInner = outerR * 0.872f
            val minorInner = outerR * 0.922f
            val majorStroke = (outerR * 0.010f).coerceAtLeast(1.3f)
            val minorStroke = (outerR * 0.0075f).coerceAtLeast(1.0f)

            for (i in 0 until 60) {
                val isMajor = i % 5 == 0
                val deg = -90.0 + i * 6.0
                val rad = deg * (PI / 180.0)
                val cosA = cos(rad).toFloat()
                val sinA = sin(rad).toFloat()
                val rStart = if (isMajor) majorInner else minorInner
                drawLine(
                    color = if (isMajor) colors.dialMajorTick else colors.dialMinorTick,
                    start = Offset(cx + rStart * cosA, cy + rStart * sinA),
                    end = Offset(cx + tickOuter * cosA, cy + tickOuter * sinA),
                    strokeWidth = if (isMajor) majorStroke else minorStroke,
                    cap = StrokeCap.Round,
                )
            }

            // 4. Translucent circular glass center (refraction/tint strictly confined to glass)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = if (colors.isDark) {
                        listOf(Color(0xF0111111), Color(0xDC0B0B0B))
                    } else {
                        listOf(Color(0xF5FFFFFF), Color(0xE6F8F8F8))
                    },
                    center = Offset(cx, cy - glassR * 0.25f),
                    radius = glassR * 1.25f,
                ),
                radius = glassR,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = colors.glassBorder,
                radius = glassR,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx()),
            )

            // 5. Finalized progress arc (clockwise from 12 o'clock)
            if (animatedSweep > 0.2f) {
                val arcStroke = (outerR * 0.020f).coerceAtLeast(2.4f)
                drawArc(
                    color = colors.accent,
                    startAngle = -90f,
                    sweepAngle = animatedSweep,
                    useCenter = false,
                    topLeft = Offset(cx - outerR, cy - outerR),
                    size = Size(outerR * 2f, outerR * 2f),
                    style = Stroke(width = arcStroke, cap = StrokeCap.Round),
                )
            }

            // 6. Thin interval-phase hand + solid tip (black in light, white in dark; zero glow/halo)
            val handRad = handAngleDeg * (PI / 180.0)
            val cosH = cos(handRad).toFloat()
            val sinH = sin(handRad).toFloat()
            val handInnerR = glassR * 1.005f
            val handTipCenter = Offset(cx + outerR * cosH, cy + outerR * sinH)
            drawLine(
                color = colors.accent,
                start = Offset(cx + handInnerR * cosH, cy + handInnerR * sinH),
                end = handTipCenter,
                strokeWidth = (outerR * 0.015f).coerceAtLeast(1.9f),
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = colors.dialHandTip,
                radius = (outerR * 0.032f).coerceAtLeast(4.2f),
                center = handTipCenter,
            )
        }

        // 7. Center typography inside the glass disk
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "FRAMES",
                color = colors.secondaryInk,
                fontFamily = ReticleFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.8.sp,
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(2.dp))

            // Blur only outgoing and incoming frame digits over 160 ms.
            AnimatedContent(
                targetState = finalizedFrames,
                transitionSpec = {
                    val dur = if (motionEnabled) 160 else 0
                    fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
                },
                label = "dial frame digits",
            ) { count ->
                val isTransitioning = motionEnabled && transition.currentState != transition.targetState
                Text(
                    text = count.toString(),
                    color = colors.ink,
                    fontFamily = ReticleFontFamily,
                    fontSize = 60.sp,
                    lineHeight = 64.sp,
                    fontWeight = FontWeight.Normal,
                    letterSpacing = (-1.5).sp,
                    style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    modifier = if (isTransitioning) Modifier.blur(2.dp) else Modifier,
                )
            }

            Text(
                text = "of $targetFrames",
                color = colors.secondaryInk,
                fontFamily = ReticleFontFamily,
                fontSize = 14.sp,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = resolvedStatusText,
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
