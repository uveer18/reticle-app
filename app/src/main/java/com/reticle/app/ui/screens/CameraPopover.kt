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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.reticle.app.ui.components.glassFilter
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.components.ReticleAnimatedCheck
import com.reticle.app.ui.components.controlFocus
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
) {
    val colors = LocalReticleColors.current
    val open = state.cameraMenuOpen
    val progress by animateFloatAsState(if (open) 1f else 0f,
        tween(if (LocalMotionEnabled.current) 420 else 0, easing = CubicBezierEasing(.2f, .8f, .2f, 1f)),
        label = "Camera panel")
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = minOf(264.dp, maxWidth * .72f)
        val right = 59.dp
        val top = 57.dp
        if (open || progress > 0f) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null,
                onClickLabel = "Close camera menu", onClick = dismiss))
            val shape = RoundedCornerShape(21.dp)
            val ime = with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() }
            val heightLimit = (maxHeight - top - ime).coerceAtLeast(90.dp)
            val left = maxWidth - right - width
            Box(Modifier.align(Alignment.TopEnd).offset(x = -right, y = top).width(width)
                .heightIn(max = heightLimit).graphicsLayer {
                    transformOrigin = TransformOrigin(1f, 0f)
                    scaleX = .34f + .66f * progress
                    scaleY = .18f + .82f * progress
                    translationY = -45.dp.toPx() * (1 - progress)
                    alpha = .3f + .7f * progress
                }.glassFilter((5 * (1f - progress)).dp).shadow(16.dp, shape).clip(shape).background(colors.background)
                .border(1.dp, colors.ink.copy(.15f), shape)) {
                // Reuse the current Compose layer, blurring only the card-sized crop.
                if (open) Box(Modifier.matchParentSize().glassFilter(23.dp, 1.3f).drawBehind {
                    if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                        translate(-left.toPx(), -top.toPx()) { drawLayer(backdrop) }
                    } else {
                        // RenderEffect is absent on software canvases. Keep the heading readable.
                        drawRect(colors.background)
                    }
                })
                Column(Modifier.background(colors.background.copy(.91f)).padding(horizontal = 17.dp)) {
                    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.CenterEnd) {
                        Box(Modifier.size(48.dp).clickable(onClick = dismiss)
                            .semantics { contentDescription = "Close camera menu" }, contentAlignment = Alignment.Center) {
                            Text("×", color = colors.ink, fontSize = 22.sp)
                        }
                    }
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 17.dp)) {
                        if (!state.isConnected) {
                            offlineMenu()
                        } else {
                            listOf("Model" to (state.modelName.ifBlank { state.cameraChipLabel }),
                                "Camera Wi-Fi" to compactSsid(state.wifiSsid),
                                "Camera status" to state.cameraReadinessLabel).forEach { (key, value) ->
                                Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 37.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(key, color = colors.ink, fontSize = 13.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(value, modifier = Modifier.weight(1f), color = colors.secondaryInk, fontSize = 13.sp,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)
                                .toggleable(state.rawConfirmed, enabled = open && !state.isSessionActive && !controlsBusy,
                                    role = Role.Checkbox, onValueChange = confirm)
                                .semantics { contentDescription = "RAW confirmed" },
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("RAW confirmed", Modifier.weight(1f), fontSize = 14.sp, color = colors.ink)
                                ReticleAnimatedCheck(checked = state.rawConfirmed, size = 22.dp, square = true, enabled = !state.isSessionActive)
                            }
                            controls()
                            Spacer(Modifier.height(8.dp))
                            Box(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(13.dp))
                                .background(colors.dialRing).clickable(enabled = open && !state.isSessionActive && !controlsBusy, onClick = disconnect),
                                contentAlignment = Alignment.Center) {
                                Text("Disconnect", color = if (state.isSessionActive) colors.secondaryInk else colors.ink,
                                    fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.TopEnd).offset(x = -right - (width - 99.dp) * progress,
            y = 13.5.dp + 50.5.dp * progress).width(82.dp).height(48.dp).controlFocus()
            .clickable(role = Role.Button, onClick = if (open) dismiss else if (!state.isConnected) pair else toggle)
            .semantics { contentDescription = if (state.isConnected) "Camera menu ${state.cameraChipLabel}" else "Offline, tap to connect camera" },
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            val online = state.isConnected && !state.isNetworkInterrupted && !state.session.isRecovering
            Box(Modifier.size(7.dp).background(colors.accent.copy(if (online) 1f else .25f),
                androidx.compose.foundation.shape.CircleShape))
            Text(if (state.isConnected) state.cameraChipLabel else "Offline", Modifier.weight(1f, fill = false),
                color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                letterSpacing = (-.3).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(Modifier.size(9.dp).graphicsLayer { rotationZ = progress * 180f }) {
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
) {
    var manual by remember { mutableStateOf(false) }
    val colors = LocalReticleColors.current
    androidx.activity.compose.BackHandler(enabled = manual) {
        manual = false
        clearPassword()
    }
    if (!manual) {
        SettingLine("Scan QR", "›", onScan)
        SettingLine("Connect manually", "›", { manual = true })
        form.qrErrorMessage?.let { Text(it, fontSize = 13.sp, color = colors.accent) }
    } else {
        SettingLine("‹  Pair camera", "", { clearPassword(); manual = false })
        OutlinedTextField(form.ssidInput, onSsid, singleLine = true, label = { Text("Camera Wi-Fi") },
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(form.passwordInput, onPassword, singleLine = true, label = { Text("Password") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth())
        form.manualErrorMessage?.let { Text(it, fontSize = 13.sp, color = colors.accent) }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(48.dp).clip(CircleShape).background(colors.ink)
            .clickable(role = Role.Button, onClick = onConnect), contentAlignment = Alignment.Center) {
            Text("Connect", color = colors.background, fontWeight = FontWeight.Medium)
        }
    }
}
