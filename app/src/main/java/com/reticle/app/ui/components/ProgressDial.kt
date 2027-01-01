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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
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
        tween(if (motionEnabled) 500 else 0, easing = CssEase), label = "Finalized sweep",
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
        val gap = if (maxHeight < 310.dp) 8.dp else 22.dp
        val face = minOf(diameter, maxWidth * .76f, maxHeight - gap - 28.dp).coerceAtLeast(0.dp)
        // Center the glass on exactly the same layout node as the SVG face.
        val statusHeight = with(LocalDensity.current) { 20.sp.toDp() }
        val offset = 7.dp - (gap + statusHeight) / 2
        if (face >= 96.dp) {
            val field = with(LocalDensity.current) { Size(maxWidth.toPx(), maxHeight.toPx()) }
            val lensSize = face * .89f
            Canvas(Modifier.matchParentSize()) {
                val lens = center + Offset(0f, offset.toPx())
                val radius = lensSize.toPx() / 2
                val cutout = Path().apply { addOval(Rect(lens, radius)) }
                clipPath(cutout, ClipOp.Difference) {
                    drawDotField(colors.dialDot, size, center, 0f)
                    val shadowCenter = lens + Offset(0f, 8.dp.toPx())
                    val spread = 29.dp.toPx()
                    drawCircle(Brush.radialGradient(
                        0f to Color.Black.copy(.024f),
                        radius / (radius + spread) to Color.Black.copy(.012f),
                        1f to Color.Transparent,
                        center = shadowCenter, radius = radius + spread,
                    ), radius + spread, shadowCenter)
                }
            }
            Box(Modifier.offset(y = offset).size(lensSize).clip(CircleShape)) {
                Canvas(Modifier.matchParentSize().glassFilter(2.1.dp, 1.5f)) {
                    drawRect(colors.background)
                    drawDotField(colors.dialDot, field, center - Offset(0f, offset.toPx()), center.x)
                }
                Canvas(Modifier.matchParentSize()) {
                    drawRect(colors.background.copy(.65f))
                    drawCircle(Brush.verticalGradient(listOf(Color.White.copy(.31f), Color.Transparent,
                        Color.Black.copy(.047f))), center.x - .5.dp.toPx(), style = Stroke(1.dp.toPx()))
                }
            }
        }
        Column(Modifier.offset(y = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (face >= 96.dp) {
                Box(Modifier.size(face), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.matchParentSize()) {
                        val k = size.width / 300
                        drawCircle(colors.dialRing, 145 * k, style = Stroke(3 * k))
                        repeat(60) { tick ->
                            val major = tick % 5 == 0
                            rotate(tick * 6f) {
                                drawLine(if (major) colors.dialMajorTick else colors.dialMinorTick,
                                    Offset(center.x, 16 * k), Offset(center.x, (if (major) 29 else 22) * k),
                                    (if (major) 1.5f else 1f) * k)
                            }
                        }
                    }
                    Canvas(Modifier.matchParentSize()) {
                        val k = size.width / 300
                        if (sweep == 0f) drawCircle(colors.accent, 1.75f * k, Offset(center.x, 5 * k))
                        else drawArc(colors.accent, -90f, sweep, false, Offset(5*k, 5*k),
                            Size(290*k, 290*k), style = Stroke(3.5f*k, cap = StrokeCap.Round))
                        if (shouldInterpolate || staticHandPhaseOverride != null) {
                            val phase = staticHandPhaseOverride ?: DialPhaseMath.intervalPhase(
                                nextSlotDeadlineElapsedMs, liveNowMs, intervalMs)
                            rotate(360f * phase) {
                                drawLine(colors.accent, Offset(center.x, 11*k), Offset(center.x, 30*k),
                                    2.4f*k, StrokeCap.Round)
                                drawCircle(colors.ink, 4.5f*k, Offset(center.x, 5*k))
                            }
                        }
                    }
                    val scale = minOf(1f, face.value / (240 * LocalDensity.current.fontScale))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val numberHeight = when { finalizedFrames > 999 -> 55; finalizedFrames > 99 -> 69; else -> 86 }
                        AnimatedContent(finalizedFrames, modifier = Modifier.height(with(LocalDensity.current) {
                            (numberHeight * scale).sp.toDp()
                        }).wrapContentHeight(unbounded = true), transitionSpec = {
                            val t = if (motionEnabled) 320 else 0
                            (fadeIn(tween(t, easing = CssEase), .1f) + slideInVertically(tween(t, easing = CssEase)) {
                                (it * .047f).toInt()
                            }) togetherWith fadeOut(tween(t / 2))
                        }, label = "Finalized digits") { count ->
                            val blur by transition.animateFloat({ tween(if (motionEnabled) 320 else 0, easing = CssEase) },
                                label = "Digit blur") { if (it == EnterExitState.Visible) 0f else 6f }
                            val font = (when { count > 999 -> 55; count > 99 -> 69; else -> 86 }) * scale
                            Text("$count", Modifier.offset(x = 1.dp, y = (-1 * scale).dp).glassFilter(blur.dp), color = colors.ink,
                                fontFamily = ReticleFontFamily, fontSize = font.sp, lineHeight = font.sp,
                                letterSpacing = (-5.6f * scale).sp, style = TextStyle(fontFeatureSettings = "tnum"))
                        }
                        Spacer(Modifier.height((3 * scale).dp))
                        Text("/ $targetFrames", color = colors.secondaryInk, fontFamily = ReticleFontFamily,
                            fontSize = (23*scale).sp, lineHeight = (28*scale).sp, letterSpacing = (-1).sp)
                        Spacer(Modifier.height((14 * scale).dp))
                        Text(if (sessionVisible) "FINALIZED" else "FRAMES", color = colors.secondaryInk,
                            fontFamily = ReticleFontFamily, fontWeight = FontWeight.SemiBold,
                            fontSize = (10*scale).sp, lineHeight = (12*scale).sp, letterSpacing = (1.15f*scale).sp)
                    }
                }
                Spacer(Modifier.height(gap))
            } else {
                Text("$finalizedFrames / $targetFrames", fontFamily = ReticleFontFamily, color = colors.ink)
            }
            Text(status, color = if (isRunning) colors.accent else colors.ink, fontFamily = ReticleFontFamily,
                fontWeight = FontWeight.Medium, fontSize = 13.sp, letterSpacing = (-.3).sp, lineHeight = 20.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal val CssEase = CubicBezierEasing(.25f, .1f, .25f, 1f)

// The same 13 dp tile lattice is sampled in screen and lens coordinates.
// Distortion falls to zero at the rim so the two fields meet without a seam.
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
