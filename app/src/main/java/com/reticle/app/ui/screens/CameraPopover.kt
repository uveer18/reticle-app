package com.reticle.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.ui.components.ReticleAnimatedCheck
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily

/**
 * Anchored glass popover (`09 · Camera menu`, `10 · RAW confirmed`):
 * - Expands below the `α7 II ⌄` header chip over 240 ms without covering `reticle`
 * - Shows actual Wi-Fi SSID and readiness
 * - Entire `RAW confirmed` row toggles the custom animated checkbox (`Role.Checkbox`)
 * - Locks RAW and Disconnect while a capture session is active
 * - Collapses on outside tap or Back
 */
@Composable
fun CameraPopoverOverlay(
    visible: Boolean,
    cameraChipLabel: String,
    showStatusDot: Boolean,
    wifiDisplayName: String,
    cameraReadinessLabel: String,
    rawConfirmed: Boolean,
    controlsLocked: Boolean,
    onToggleRawConfirmed: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val animDuration = if (motionEnabled) 240 else 0

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(animDuration)),
        exit = fadeOut(tween(if (motionEnabled) 180 else 0)),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.glassScrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 66.dp, end = 22.dp)
                    .width(256.dp),
            ) {
                AnimatedVisibility(
                    visible = visible,
                    enter = fadeIn(tween(animDuration)) +
                        scaleIn(
                            initialScale = 0.92f,
                            transformOrigin = TransformOrigin(0.75f, 0f),
                            animationSpec = tween(animDuration, easing = FastOutSlowInEasing),
                        ) +
                        expandVertically(
                            expandFrom = Alignment.Top,
                            animationSpec = tween(animDuration, easing = FastOutSlowInEasing),
                        ),
                    exit = fadeOut(tween(if (motionEnabled) 180 else 0)) +
                        scaleOut(
                            targetScale = 0.92f,
                            transformOrigin = TransformOrigin(0.75f, 0f),
                            animationSpec = tween(if (motionEnabled) 180 else 0),
                        ) +
                        shrinkVertically(
                            shrinkTowards = Alignment.Top,
                            animationSpec = tween(if (motionEnabled) 180 else 0),
                        ),
                ) {
                    val shape = RoundedCornerShape(24.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(
                                elevation = if (colors.isDark) 14.dp else 18.dp,
                                shape = shape,
                                ambientColor = colors.ink.copy(alpha = 0.14f),
                                spotColor = colors.ink.copy(alpha = 0.12f),
                            )
                            .clip(shape)
                            .background(colors.glassFill)
                            .border(1.dp, colors.glassBorder, shape)
                            // Consume taps inside the card so outside-tap scrim doesn't dismiss prematurely.
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {},
                            )
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        // Shared model heading row (clears original header chip, rotates chevron, collapses on tap)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button, onClick = onDismiss),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                if (showStatusDot) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(colors.accent),
                                    )
                                }
                                Text(
                                    text = cameraChipLabel,
                                    color = colors.ink,
                                    fontFamily = ReticleFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Text(
                                text = "⌃",
                                color = colors.ink,
                                fontSize = 15.sp,
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))

                        // Wi-Fi row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 40.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Wi-Fi",
                                color = colors.ink,
                                fontFamily = ReticleFontFamily,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = compactSsid(wifiDisplayName),
                                color = colors.secondaryInk,
                                fontFamily = ReticleFontFamily,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Camera readiness row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 40.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Camera",
                                color = colors.ink,
                                fontFamily = ReticleFontFamily,
                                fontSize = 15.sp,
                            )
                            Text(
                                text = cameraReadinessLabel,
                                color = colors.secondaryInk,
                                fontFamily = ReticleFontFamily,
                                fontSize = 14.sp,
                                maxLines = 1,
                            )
                        }

                        // RAW confirmed toggle row (entire row interactive, >= 48 dp, Checkbox semantics)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    enabled = !controlsLocked,
                                    role = Role.Checkbox,
                                    onClick = { onToggleRawConfirmed(!rawConfirmed) },
                                )
                                .semantics {
                                    contentDescription = "RAW confirmed"
                                    toggleableState = if (rawConfirmed) ToggleableState.On else ToggleableState.Off
                                },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "RAW confirmed",
                                color = if (controlsLocked) colors.secondaryInk else colors.ink,
                                fontFamily = ReticleFontFamily,
                                fontSize = 15.sp,
                            )
                            ReticleAnimatedCheck(
                                checked = rawConfirmed,
                                enabled = !controlsLocked,
                                size = 24.dp,
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Disconnect row (locked during active capture)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(
                                    enabled = !controlsLocked,
                                    role = Role.Button,
                                    onClick = onDisconnect,
                                ),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = "Disconnect",
                                color = if (controlsLocked) {
                                    colors.accent.copy(alpha = 0.35f)
                                } else {
                                    colors.accent
                                },
                                fontFamily = ReticleFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Normal,
                            )
                        }
                    }
                }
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
