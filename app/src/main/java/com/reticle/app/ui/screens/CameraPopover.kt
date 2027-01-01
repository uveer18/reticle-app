package com.reticle.app.ui.screens

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.BuildConfig
import com.reticle.app.ui.components.LocalControlFocus
import com.reticle.app.ui.components.ReticleAnimatedCheck
import com.reticle.app.ui.components.controlFocus
import com.reticle.app.ui.components.glassFilter
import com.reticle.app.ui.components.rememberReticleHaptics
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors

/** One header chip travels into the panel and remains its heading during reversal. */
@Composable
fun CameraPopoverOverlay(
    state: SessionScreenUiState,
    backdrop: GraphicsLayer,
    pair: () -> Unit,
    toggle: () -> Unit,
    dismiss: () -> Unit,
    confirm: (Boolean) -> Unit,
    disconnect: () -> Unit,
    offlineMenu: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    controlsBusy: Boolean,
    predictiveDismissProgress: Float = 0f,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    val focus = LocalControlFocus.current
    val open = state.cameraMenuOpen

    // Clear focus border immediately before the popup begins closing or predictive-back dismissing.
    LaunchedEffect(open, predictiveDismissProgress > 0.01f) {
        if (!open || predictiveDismissProgress > 0.01f) {
            focus?.clearImmediate()
        }
    }
    fun dismissClean() {
        focus?.clearImmediate()
        dismiss()
    }

    val openProgress by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (motionEnabled) (if (open) 300 else 200) else 0,
            easing = CubicBezierEasing(.2f, .8f, .2f, 1f),
        ),
        label = "Camera panel",
    )
    // Faster fade for background scrim & inner items so surrounding content settles briskly.
    val contentAlpha by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) (if (open) 130 else 70) else 0),
        label = "Camera panel items",
    )
    val scrimAlpha by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) (if (open) 110 else 75) else 0),
        label = "Camera panel scrim",
    )

    val effectiveProgress = (openProgress * (1f - predictiveDismissProgress * 0.45f)).coerceIn(0f, 1f)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = minOf(264.dp, maxWidth * .72f)
        val right = 59.dp
        val top = 57.dp
        if (open || openProgress > 0f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        colors.background.copy(
                            alpha = (if (colors.isDark) 0.44f else 0.30f) *
                                scrimAlpha * (1f - predictiveDismissProgress),
                        ),
                    )
                    .clickable(
                        remember { MutableInteractionSource() },
                        indication = null,
                        onClickLabel = "Close camera menu",
                        onClick = {
                            haptics.button()
                            dismissClean()
                        },
                    ),
            )
            val shape = RoundedCornerShape(21.dp)
            val ime = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
            val heightLimit = (maxHeight - top - ime).coerceAtLeast(90.dp)
            val left = maxWidth - right - width

            // Keep elevation shadow outside any RenderEffect blur layer so it never clips into a box artifact.
            val cardAlpha = (effectiveProgress * 1.6f).coerceIn(0f, 1f)
            val shadowElevation = (10f * effectiveProgress).dp
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = -right, y = top)
                    .width(width)
                    .heightIn(max = heightLimit)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(1f, 0f)
                        scaleX = .36f + .64f * effectiveProgress
                        scaleY = .20f + .80f * effectiveProgress
                        translationY = -42.dp.toPx() * (1 - effectiveProgress)
                        alpha = cardAlpha
                    }
                    .shadow(
                        elevation = shadowElevation,
                        shape = shape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = if (colors.isDark) 0.24f else 0.10f),
                        spotColor = Color.Black.copy(alpha = if (colors.isDark) 0.34f else 0.14f),
                    )
                    .clip(shape)
                    .background(colors.background)
                    .border(1.dp, colors.ink.copy(if (colors.isDark) .16f else .12f), shape),
            ) {
                // Reuse the current Compose layer, blurring only the clipped card-sized crop.
                if (open) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .glassFilter(23.dp, 1.3f)
                            .drawBehind {
                                if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                                    translate(-left.toPx(), -top.toPx()) { drawLayer(backdrop) }
                                } else {
                                    drawRect(colors.background)
                                }
                            },
                    )
                }
                Column(
                    Modifier
                        .background(colors.background.copy(.92f))
                        .padding(horizontal = 17.dp),
                ) {
                    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.CenterEnd) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .controlFocus(CircleShape, enabled = open)
                                .clickable {
                                    haptics.button()
                                    dismissClean()
                                }
                                .semantics { contentDescription = "Close camera menu" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("×", color = colors.ink, fontSize = 22.sp)
                        }
                    }
                    Column(
                        Modifier
                            .graphicsLayer { alpha = contentAlpha }
                            .verticalScroll(rememberScrollState())
                            .padding(bottom = 17.dp),
                    ) {
                        if (!state.isConnected) {
                            offlineMenu()
                        } else {
                            listOf(
                                "Model" to (state.modelName.ifBlank { state.cameraChipLabel }),
                                "Camera Wi-Fi" to compactSsid(state.wifiSsid),
                                "Camera status" to state.cameraReadinessLabel,
                            ).forEach { (key, value) ->
                                Row(
                                    Modifier.fillMaxWidth().defaultMinSize(minHeight = 37.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(key, color = colors.ink, fontSize = 13.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        value,
                                        modifier = Modifier.weight(1f),
                                        color = colors.secondaryInk,
                                        fontSize = 13.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            // Battery indicator row (reported from Sony getEvent batteryInfo when camera exposes it)
                            Row(
                                Modifier.fillMaxWidth().defaultMinSize(minHeight = 37.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Battery", color = colors.ink, fontSize = 13.sp)
                                Spacer(Modifier.weight(1f))
                                val pct = state.batteryPercent
                                if (pct != null) {
                                    val low = pct <= 20 || state.batteryStatus?.contains("NearEnd", ignoreCase = true) == true
                                    BatteryGlyph(
                                        percent = pct,
                                        fillColor = if (low) colors.accent else colors.ink,
                                        outlineColor = colors.secondaryInk,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        "$pct%",
                                        color = if (low) colors.accent else colors.secondaryInk,
                                        fontSize = 13.sp,
                                    )
                                } else {
                                    Text("Not reported", color = colors.secondaryInk, fontSize = 12.sp)
                                }
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .controlFocus(RoundedCornerShape(12.dp), enabled = open)
                                    .toggleable(
                                        value = state.rawConfirmed,
                                        enabled = open && !state.isSessionActive && !controlsBusy,
                                        role = Role.Checkbox,
                                        onValueChange = { next ->
                                            haptics.toggle(next)
                                            confirm(next)
                                        },
                                    )
                                    .semantics { contentDescription = "RAW confirmed" },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("RAW confirmed", Modifier.weight(1f), fontSize = 14.sp, color = colors.ink)
                                ReticleAnimatedCheck(
                                    checked = state.rawConfirmed,
                                    size = 22.dp,
                                    square = true,
                                    enabled = !state.isSessionActive,
                                )
                            }
                            controls()
                            Spacer(Modifier.height(8.dp))
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .controlFocus(RoundedCornerShape(13.dp), enabled = open)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(colors.dialRing)
                                    .clickable(enabled = open && !state.isSessionActive && !controlsBusy) {
                                        haptics.button()
                                        focus?.clearImmediate()
                                        disconnect()
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "Disconnect",
                                    color = if (state.isSessionActive) colors.secondaryInk else colors.ink,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .offset(
                    x = -right - (width - 99.dp) * effectiveProgress,
                    y = 13.5.dp + 50.5.dp * effectiveProgress,
                )
                .width(82.dp)
                .height(48.dp)
                .controlFocus()
                .clickable(role = Role.Button) {
                    haptics.button()
                    if (open) dismissClean() else if (!state.isConnected) pair() else toggle()
                }
                .semantics {
                    contentDescription = if (state.isConnected) {
                        "Camera menu ${state.cameraChipLabel}"
                    } else {
                        "Offline, tap to connect camera"
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val online = state.isConnected && !state.isNetworkInterrupted && !state.session.isRecovering
            Box(
                Modifier
                    .size(7.dp)
                    .background(colors.accent.copy(if (online) 1f else .25f), CircleShape),
            )
            Text(
                if (state.isConnected) state.cameraChipLabel else "Offline",
                Modifier.weight(1f, fill = false),
                color = colors.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Canvas(Modifier.size(9.dp).graphicsLayer { rotationZ = effectiveProgress * 180f }) {
                val mid = Offset(center.x, size.height * .75f)
                drawLine(colors.ink, Offset(1.dp.toPx(), center.y), mid, 1.dp.toPx(), StrokeCap.Round)
                drawLine(colors.ink, mid, Offset(size.width - 1.dp.toPx(), center.y), 1.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

/**
 * Formats long Sony Direct SSIDs (e.g. `DIRECT-fEE0:ILCE-7M2`) into concise
 * middle-ellipsized display strings (`DIRECT-…7M2`) matching `09.png`/`10.png`.
 */
fun compactSsid(ssid: String?): String {
    val clean = ssid?.trim().orEmpty()
    if (clean.isEmpty()) return "Offline"
    if (clean.length <= 14) return clean
    return "${clean.take(7)}…${clean.takeLast(3)}"
}

@Composable
internal fun OfflineMenu(
    form: com.reticle.app.ui.PrototypeFormState,
    onScan: () -> Unit,
    onSsid: (String) -> Unit,
    onPassword: (String) -> Unit,
    clearPassword: () -> Unit,
    onConnect: () -> Unit,
    onEnableSimulator: (() -> Unit)? = null,
) {
    var manual by remember { mutableStateOf(false) }
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    androidx.activity.compose.BackHandler(enabled = manual) {
        haptics.button()
        manual = false
        clearPassword()
    }
    if (!manual) {
        SettingLine("Scan QR", "›", onScan)
        SettingLine("Connect manually", "›", { manual = true })
        if (BuildConfig.ENABLE_DEBUG_SIMULATOR && onEnableSimulator != null) {
            SettingLine("Debug simulator", "›", onEnableSimulator)
        }
        form.qrErrorMessage?.let { Text(it, fontSize = 13.sp, color = colors.accent) }
    } else {
        SettingLine("‹  Pair camera", "", { clearPassword(); manual = false })
        OutlinedTextField(
            form.ssidInput,
            onSsid,
            singleLine = true,
            label = { Text("Camera Wi-Fi") },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            form.passwordInput,
            onPassword,
            singleLine = true,
            label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        form.manualErrorMessage?.let { Text(it, fontSize = 13.sp, color = colors.accent) }
        Spacer(Modifier.height(12.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .controlFocus(CircleShape)
                .clip(CircleShape)
                .background(colors.ink)
                .clickable(role = Role.Button) {
                    haptics.primaryAction()
                    onConnect()
                },
            contentAlignment = Alignment.Center,
        ) {
            Text("Connect", color = colors.background, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun BatteryGlyph(
    percent: Int,
    fillColor: Color,
    outlineColor: Color,
) {
    val clamped = percent.coerceIn(0, 100) / 100f
    Canvas(Modifier.size(width = 22.dp, height = 11.dp)) {
        val stroke = 1.2.dp.toPx()
        val nubW = 2.dp.toPx()
        val bodyW = size.width - nubW - 1.dp.toPx()
        val bodyH = size.height
        drawRoundRect(
            color = outlineColor,
            topLeft = Offset(stroke / 2f, stroke / 2f),
            size = Size(bodyW - stroke, bodyH - stroke),
            cornerRadius = CornerRadius(2.5.dp.toPx()),
            style = Stroke(stroke),
        )
        // Terminal nub
        val nubH = bodyH * 0.44f
        drawRoundRect(
            color = outlineColor,
            topLeft = Offset(bodyW + 0.8.dp.toPx(), (bodyH - nubH) / 2f),
            size = Size(nubW, nubH),
            cornerRadius = CornerRadius(1.dp.toPx()),
        )
        // Charge level fill
        val pad = 2.2.dp.toPx()
        val fillMaxW = (bodyW - pad * 2f).coerceAtLeast(0f)
        if (clamped > 0f && fillMaxW > 0f) {
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(pad, pad),
                size = Size((fillMaxW * clamped).coerceAtLeast(2.dp.toPx()), (bodyH - pad * 2f).coerceAtLeast(1f)),
                cornerRadius = CornerRadius(1.dp.toPx()),
            )
        }
    }
}
