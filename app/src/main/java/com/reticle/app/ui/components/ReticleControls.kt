package com.reticle.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.screens.PrimaryActionKind
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlin.math.roundToInt

/**
 * Custom-drawn circular checkbox indicator:
 * - Unchecked: restrained circular ring
 * - Checked: accent fill with animated 120 ms white check path
 */
@Composable
fun ReticleAnimatedCheck(
    checked: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    enabled: Boolean = true,
    square: Boolean = false,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val checkProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 120 else 0),
        label = "check progress",
    )
    val fillAlpha = if (enabled) 1f else 0.45f

    Canvas(modifier = modifier.size(size)) {
        val radius = this.size.minDimension * 0.46f
        val center = Offset(this.size.width / 2f, this.size.height / 2f)
        val strokeWidth = (this.size.minDimension * 0.08f).coerceAtLeast(1.5f)

        if (square) {
            val inset = strokeWidth / 2
            drawRoundRect(if (checked) colors.ink.copy(fillAlpha) else colors.secondaryInk,
                Offset(inset, inset), Size(this.size.width - strokeWidth, this.size.height - strokeWidth),
                CornerRadius(6.dp.toPx()), style = if (checked) androidx.compose.ui.graphics.drawscope.Fill else Stroke(strokeWidth))
        } else if (checkProgress <= 0.01f) {
            drawCircle(colors.mutedInk.copy(alpha = colors.mutedInk.alpha * fillAlpha),
                radius, center, style = Stroke(width = strokeWidth))
        } else {
            drawCircle(colors.accent.copy(alpha = fillAlpha), radius, center)
        }
        if (checkProgress > 0.01f) {
            val w = this.size.width
            val h = this.size.height
            val fullPath = Path().apply {
                moveTo(w * 0.30f, h * 0.51f)
                lineTo(w * 0.44f, h * 0.65f)
                lineTo(w * 0.71f, h * 0.37f)
            }
            val measure = PathMeasure().apply { setPath(fullPath, false) }
            val segment = Path()
            measure.getSegment(0f, measure.length * checkProgress, segment, true)
            drawPath(
                path = segment,
                color = (if (square) colors.background else colors.onAccent).copy(alpha = fillAlpha),
                style = Stroke(
                    width = (this.size.minDimension * 0.095f).coerceAtLeast(1.8f),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/**
 * Custom physical-sliding preference switch (`25 · Settings`):
 * Thumb physically translates left/right across the pill track, RTL-aware.
 */
@Composable
fun ReticleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    val fraction by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 250 else 0),
        label = "switch thumb",
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) colors.ink else colors.dialRing,
        animationSpec = tween(durationMillis = if (motionEnabled) 250 else 0),
        label = "switch track",
    )

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 52.dp, minHeight = 48.dp)
            .clickable(
                enabled = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    val next = !checked
                    haptics.toggle(next)
                    onCheckedChange(next)
                },
            )
            .semantics {
                contentDescription = contentDescriptionText
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                stateDescription = if (checked) "On" else "Off"
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(width = 42.dp, height = 25.dp)) {
            val w = size.width
            val h = size.height
            val trackRadius = h / 2f
            drawRoundRect(
                color = if (enabled) trackColor else trackColor.copy(alpha = trackColor.alpha * .45f),
                cornerRadius = CornerRadius(trackRadius, trackRadius),
                size = size,
            )
            val inset = 4.dp.toPx()
            val thumbRadius = (h - inset * 2f) / 2f
            val minX = inset + thumbRadius
            val maxX = w - inset - thumbRadius
            val visualFraction = if (rtl) 1f - fraction else fraction
            val thumbX = minX + (maxX - minX) * visualFraction
            drawCircle(
                color = if (checked) colors.background else colors.ink,
                radius = thumbRadius,
                center = Offset(thumbX, h / 2f),
            )
        }
    }
}

/**
 * Full-width flat accent pill button (`Connect`, `Cancel`, `Retry`, `Apply`, `Review session`).
 * Flat geometry, zero permanent outline, press scale 0.97 -> settle.
 */
@Composable
fun ReticlePrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.97f else 1f,
        animationSpec = tween(durationMillis = if (motionEnabled) 100 else 0),
        label = "pill press scale",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(
                color = if (enabled) colors.accent else colors.accent.copy(alpha = 0.35f),
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    haptics.primaryAction()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.onAccent,
            fontFamily = ReticleFontFamily,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Circular bottom primary capture action (up to 124 dp):
 * Connect / Start / Stop / Wait / Reset. Flat fill, press scale 0.96.
 */
@Composable
fun ReticleActionCircleButton(
    label: String,
    kind: PrimaryActionKind,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 124.dp,
    enabled: Boolean = true,
) {
    val colors = LocalReticleColors.current
    val motion = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val factor by animateFloatAsState(if (pressed) .96f else 1f, tween(if (motion) 220 else 0, easing = CssEase),
        label = "Capture button")
    val (fill, ink) = when (kind) {
        PrimaryActionKind.STOP, PrimaryActionKind.WAIT -> colors.ink to colors.background
        PrimaryActionKind.RESET -> colors.dialRing to colors.ink
        else -> colors.accent to colors.onAccent
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(Modifier.size(diameter).graphicsLayer {
            scaleX = factor
            scaleY = factor
            alpha = if (enabled) 1f else .3f
        }.clip(CircleShape).background(fill)
            .clickable(enabled = enabled, role = Role.Button, interactionSource = source,
                indication = null, onClick = {
                    haptics.primaryAction()
                    onClick()
                }),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            Canvas(Modifier.size(25.dp)) {
                scale(size.width / 24, size.height / 24, Offset.Zero) {
                    when (kind) {
                        PrimaryActionKind.STOP, PrimaryActionKind.WAIT ->
                            drawRoundRect(ink, Offset(3f, 3f), Size(18f, 18f), CornerRadius(4f))
                        PrimaryActionKind.RESET -> {
                            drawArc(ink, 193f, 304f, false, Offset(3f, 3f), Size(18f, 18f),
                                style = Stroke(1.7f, cap = StrokeCap.Round))
                            drawPath(Path().apply {
                                moveTo(3f, 4f)
                                lineTo(3f, 10f)
                                lineTo(9f, 10f)
                            }, ink, style = Stroke(1.7f, cap = StrokeCap.Round))
                        }
                        PrimaryActionKind.CONNECT -> {
                            drawPath(Path().apply {
                                moveTo(3f, 7f)
                                lineTo(7f, 7f)
                                lineTo(9f, 4f)
                                lineTo(15f, 4f)
                                lineTo(17f, 7f)
                                lineTo(21f, 7f)
                                lineTo(21f, 20f)
                                lineTo(3f, 20f)
                                close()
                            }, ink, style = Stroke(1.7f, join = StrokeJoin.Round))
                            drawCircle(ink, 4f, Offset(12f, 13f), style = Stroke(1.7f))
                        }
                        PrimaryActionKind.START -> drawPath(Path().apply {
                            moveTo(7f, 4.5f)
                            quadraticTo(7f, 3f, 8.5f, 4f)
                            lineTo(20f, 11f)
                            quadraticTo(21.5f, 12f, 20f, 13f)
                            lineTo(8.5f, 20f)
                            quadraticTo(7f, 21f, 7f, 19.5f)
                            close()
                        }, ink)
                    }
                }
            }
            Text(label, color = ink, fontFamily = ReticleFontFamily, fontSize = 15.sp, lineHeight = 18.sp,
                fontWeight = FontWeight(550), maxLines = 1, letterSpacing = (-.3).sp)
        }
    }
}

/**
 * Secondary flat text action (`Enter manually`, `Pair camera`, `Cancel`, `Back`, `Discard session`).
 */
@Composable
fun ReticleTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = LocalReticleColors.current.ink,
    enabled: Boolean = true,
) {
    val haptics = rememberReticleHaptics()
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 88.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptics.button()
                    onClick()
                },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) color else color.copy(alpha = 0.4f),
            fontFamily = ReticleFontFamily,
            fontSize = 15.sp,
            fontWeight = FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * Rounded full-width list/option row (`#F4F4F4` light / `#161616` dark) with
 * transient outline on press, hover, or accessible focus only (never permanent outlines).
 */
@Composable
fun ReticlePillRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val outlineAlpha by animateFloatAsState(
        targetValue = if ((pressed || focused || hovered) && onClick != null && enabled) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 120 else 0),
        label = "transient row outline",
    )

    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(shape)
            .background(colors.surfaceRow)
            .then(
                if (outlineAlpha > 0.01f) {
                    Modifier.border(1.dp, colors.focusOutline.copy(alpha = colors.focusOutline.alpha * outlineAlpha), shape)
                } else {
                    Modifier
                },
            )
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        role = role,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = {
                            haptics.button()
                            onClick()
                        },
                    )
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        content = content,
    )
}

/**
 * Standard `< Back` + display heading + optional subtitle used across Pairing,
 * Recovery, and Settings flows (`02`–`07`, `22`–`27`).
 */
@Composable
fun ReticleBackHeader(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = if (subtitle.isNullOrBlank()) 12.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 34.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) {
                        haptics.button()
                        onBack()
                    }
                    .padding(end = 6.dp)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = "‹",
                    color = colors.ink,
                    fontFamily = ReticleFontFamily,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
            Text(
                text = title,
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 21.sp,
                lineHeight = 26.sp,
                letterSpacing = (-0.6).sp,
                fontWeight = FontWeight(550),
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                color = colors.secondaryInk,
                fontFamily = ReticleFontFamily,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
        }
    }
}

/**
 * Custom horizontal slider matching `27 · Custom accent`:
 * - Continuous drag & tap-to-reposition
 * - Moves thumb and fill together from the exact same fraction
 * - Logical value mirrored properly in RTL
 * - Exposes TalkBack adjustable progress semantics
 */
@Composable
fun ReticleHorizontalSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
    activeColor: Color = LocalReticleColors.current.accent,
    inactiveColor: Color = LocalReticleColors.current.hairline,
    thumbColor: Color = activeColor,
) {
    val clamped = value.coerceIn(0f, 1f)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    var widthPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var lastHapticStep by remember { mutableStateOf((clamped * 20f).roundToInt()) }

    fun emitSliderValue(next: Float, alwaysTick: Boolean = false) {
        val step = (next * 20f).roundToInt()
        if (alwaysTick || step != lastHapticStep) {
            lastHapticStep = step
            haptics.detent()
        }
        onValueChange(next)
    }

    val displayValue by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = if (dragging || !motionEnabled) 0 else 120),
        label = "slider value",
    )

    fun pointerToLogical(pointerX: Float, thumbRadiusPx: Float): Float {
        val startX = thumbRadiusPx
        val endX = (widthPx - thumbRadiusPx).coerceAtLeast(startX + 1f)
        val physical = ((pointerX - startX) / (endX - startX)).coerceIn(0f, 1f)
        return if (rtl) 1f - physical else physical
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .onSizeChanged { widthPx = it.width.toFloat() }
            .pointerInput(rtl) {
                val thumbRadiusPx = 8.dp.toPx()
                detectTapGestures { offset ->
                    emitSliderValue(pointerToLogical(offset.x, thumbRadiusPx), alwaysTick = true)
                }
            }
            .pointerInput(rtl) {
                val thumbRadiusPx = 8.dp.toPx()
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        emitSliderValue(pointerToLogical(offset.x, thumbRadiusPx), alwaysTick = true)
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        emitSliderValue(pointerToLogical(change.position.x, thumbRadiusPx))
                    },
                )
            }
            .semantics {
                contentDescription = contentDescriptionText
                progressBarRangeInfo = ProgressBarRangeInfo(clamped, 0f..1f)
                stateDescription = "${(clamped * 100f).roundToInt()}%"
                setProgress { target ->
                    val next = target.coerceIn(0f, 1f)
                    onValueChange(next)
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
            val thumbRadius = 8.dp.toPx()
            val trackHeight = 8.dp.toPx()
            val startX = thumbRadius
            val endX = (size.width - thumbRadius).coerceAtLeast(startX + 1f)
            val cy = size.height / 2f

            // Inactive full rail
            drawRoundRect(
                color = inactiveColor,
                topLeft = Offset(2.dp.toPx(), cy - trackHeight / 2f),
                size = Size((size.width - 4.dp.toPx()).coerceAtLeast(0f), trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
            )

            // Active fill + thumb position (RTL-mirrored)
            val thumbX = startX + (endX - startX) * (if (rtl) 1f - displayValue else displayValue)
            val fillLeft = if (rtl) thumbX else 2.dp.toPx()
            val fillWidth = (if (rtl) size.width - 2.dp.toPx() - thumbX else thumbX - fillLeft).coerceAtLeast(0f)

            drawRoundRect(
                color = activeColor,
                topLeft = Offset(fillLeft, cy - trackHeight / 2f),
                size = Size(fillWidth, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
            )

            drawCircle(
                color = thumbColor,
                radius = thumbRadius,
                center = Offset(thumbX, cy),
            )
        }
    }
}
