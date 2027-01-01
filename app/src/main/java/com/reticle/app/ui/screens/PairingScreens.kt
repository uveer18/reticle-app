package com.reticle.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.components.ReticleBackHeader
import com.reticle.app.ui.components.ReticlePillRow
import com.reticle.app.ui.components.ReticlePrimaryPillButton
import com.reticle.app.ui.components.ReticleTextAction
import com.reticle.app.ui.components.rememberReticleHaptics
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily

/** `02 · Pair camera`: Sony QR or manual Wi-Fi only (no NFC option). */
@Composable
fun PairCameraScreen(
    onBack: () -> Unit,
    onSelectQr: () -> Unit,
    onSelectManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        ReticleBackHeader(
            title = "Pair camera",
            subtitle = "Open Smart Remote on your α7 II.",
            onBack = onBack,
        )
        Spacer(modifier = Modifier.height(28.dp))
        ReticlePillRow(onClick = onSelectQr) {
            Text("Scan Sony QR", color = colors.ink, fontFamily = ReticleFontFamily, fontSize = 16.sp)
            Text("›", color = colors.secondaryInk, fontSize = 20.sp)
        }
        Spacer(modifier = Modifier.height(12.dp))
        ReticlePillRow(onClick = onSelectManual) {
            Text("Enter Wi-Fi details", color = colors.ink, fontFamily = ReticleFontFamily, fontSize = 16.sp)
            Text("›", color = colors.secondaryInk, fontSize = 20.sp)
        }
    }
}

/**
 * `03 · Scan QR`:
 * Delegates to Google Code Scanner (no CAMERA permission required). Invalid codes
 * keep the user on this screen with retry and manual entry.
 */
@Composable
fun ScanQrScreen(
    errorMessage: String?,
    scannerStatusHint: String? = null,
    onBack: () -> Unit,
    onLaunchScanner: () -> Unit,
    onEnterManually: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        ReticleBackHeader(
            title = "Scan Sony QR",
            subtitle = "Centre the camera's code in the frame.",
            onBack = onBack,
        )

        Spacer(modifier = Modifier.weight(1f))

        // Illustrative scanner trigger frame (`[+]`); tapping launches the system Google Code Scanner
        Box(
            modifier = Modifier
                .size(216.dp)
                .align(Alignment.CenterHorizontally)
                .clip(RoundedCornerShape(28.dp))
                .background(if (colors.isDark) Color(0xFF161616) else Color(0xFF101010))
                .clickable(role = Role.Button) {
                    haptics.button()
                    onLaunchScanner()
                }
                .semantics { contentDescription = "Tap to open Sony QR scanner" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "[ + ]",
                color = Color.White,
                fontFamily = ReticleFontFamily,
                fontSize = 22.sp,
                letterSpacing = 2.sp,
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        AnimatedContent(
            targetState = errorMessage ?: scannerStatusHint,
            transitionSpec = {
                val dur = if (motionEnabled) 180 else 0
                fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
            },
            label = "qr error",
            modifier = Modifier.fillMaxWidth(),
        ) { msg ->
            if (!msg.isNullOrBlank()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = msg,
                        color = if (errorMessage != null) colors.accent else colors.secondaryInk,
                        fontFamily = ReticleFontFamily,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                    if (errorMessage != null) {
                        ReticleTextAction(
                            text = "Retry scan",
                            onClick = onLaunchScanner,
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(20.dp))
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        ReticlePrimaryPillButton(
            text = "Enter manually",
            onClick = onEnterManually,
        )
        Spacer(modifier = Modifier.height(20.dp))
    }
}

/**
 * `04 · Manual Wi-Fi`:
 * Masked credential field, validates before connecting, never logs secrets or
 * restores passwords in saved UI state.
 */
@Composable
fun ManualWifiScreen(
    ssid: String,
    password: String,
    validationError: String?,
    onSsidChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onConnect: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        ReticleBackHeader(
            title = "Camera Wi-Fi",
            subtitle = "Use the details on your camera.",
            onBack = onBack,
        )

        Spacer(modifier = Modifier.height(28.dp))

        // SSID pill field
        ReticlePillTextField(
            value = ssid,
            onValueChange = onSsidChange,
            placeholder = "DIRECT-…ILCE-7M2",
            trailingLabel = "SSID",
            masked = false,
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Masked Password pill field (never logged)
        ReticlePillTextField(
            value = password,
            onValueChange = onPasswordChange,
            placeholder = "••••••••",
            trailingLabel = "Password",
            masked = true,
        )

        Spacer(modifier = Modifier.height(14.dp))

        AnimatedContent(
            targetState = validationError,
            transitionSpec = {
                val dur = if (motionEnabled) 180 else 0
                fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
            },
            label = "manual wifi error",
        ) { err ->
            if (!err.isNullOrBlank()) {
                Text(
                    text = err,
                    color = colors.accent,
                    fontFamily = ReticleFontFamily,
                    fontSize = 14.sp,
                )
            } else {
                Spacer(modifier = Modifier.height(20.dp))
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        ReticlePrimaryPillButton(
            text = "Connect",
            onClick = onConnect,
        )
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
private fun ReticlePillTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    trailingLabel: String,
    masked: Boolean,
) {
    val colors = LocalReticleColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceRow)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = colors.mutedInk,
                    fontFamily = ReticleFontFamily,
                    fontSize = 15.sp,
                    maxLines = 1,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = colors.ink,
                    fontFamily = ReticleFontFamily,
                    fontSize = 15.sp,
                ),
                cursorBrush = SolidColor(colors.accent),
                visualTransformation = if (masked) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (masked) KeyboardType.Password else KeyboardType.Ascii,
                    autoCorrectEnabled = false,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = trailingLabel },
            )
        }
        Text(
            text = trailingLabel,
            color = colors.secondaryInk,
            fontFamily = ReticleFontFamily,
            fontSize = 14.sp,
        )
    }
}

/**
 * `05 · Permission needed`:
 * Explains only the missing capability, requests via Android on tap, offers
 * App Settings after permanent denial, and keeps manual pairing available.
 */
@Composable
fun PermissionNeededScreen(
    title: String,
    explanation: String,
    allowLabel: String,
    permanentlyDenied: Boolean,
    secondaryLabel: String? = "Enter manually",
    onAllowOrSettings: () -> Unit,
    onSecondary: (() -> Unit)? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReticleBackHeader(
            title = title,
            subtitle = explanation,
            onBack = onBack,
        )

        Spacer(modifier = Modifier.weight(1f))

        ReticlePrimaryPillButton(
            text = if (permanentlyDenied) "Open settings" else allowLabel,
            onClick = onAllowOrSettings,
        )
        if (secondaryLabel != null && onSecondary != null) {
            Spacer(modifier = Modifier.height(6.dp))
            ReticleTextAction(
                text = secondaryLabel,
                onClick = onSecondary,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

/**
 * `06 · Connecting`:
 * Awaits network acquisition and camera discovery. Uses a small rotating accent arc
 * only while waiting; Cancel releases pending work.
 */
@Composable
fun ConnectingScreen(
    subtitle: String = "Looking for your α7 II on camera Wi-Fi.",
    onCancel: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()

    val angle = if (motionEnabled) {
        val transition = rememberInfiniteTransition(label = "connecting arc")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "connecting rotation",
        )
        animated
    } else {
        -90f
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReticleBackHeader(
            title = "Connecting",
            subtitle = subtitle,
            onBack = onBack,
        )

        Spacer(modifier = Modifier.weight(1f))

        Canvas(
            modifier = Modifier
                .size(64.dp)
                .semantics { contentDescription = "Connecting to camera" },
        ) {
            val stroke = 2.6.dp.toPx()
            val inset = stroke / 2f
            drawArc(
                color = colors.accent,
                startAngle = angle,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        ReticlePrimaryPillButton(
            text = "Cancel",
            onClick = onCancel,
        )
        Spacer(modifier = Modifier.height(20.dp))
    }
}

/**
 * `07 · Connection failed`:
 * Shows safe actionable cause with Retry (connection only) or return to pairing.
 */
@Composable
fun ConnectionFailedScreen(
    cause: String = "Check camera Wi-Fi and Smart Remote, then retry.",
    canRetry: Boolean = true,
    onRetry: () -> Unit,
    onPairCamera: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReticleBackHeader(
            title = "Camera unavailable",
            subtitle = cause,
            onBack = onBack,
        )

        Spacer(modifier = Modifier.weight(1f))

        ReticlePrimaryPillButton(
            text = "Retry",
            enabled = canRetry,
            onClick = onRetry,
        )
        Spacer(modifier = Modifier.height(6.dp))
        ReticleTextAction(
            text = "Pair camera",
            onClick = onPairCamera,
        )
        Spacer(modifier = Modifier.height(14.dp))
    }
}
