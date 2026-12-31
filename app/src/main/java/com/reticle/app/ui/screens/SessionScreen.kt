package com.reticle.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.ui.components.MechanicalWheel
import com.reticle.app.ui.components.ProgressDial
import com.reticle.app.ui.components.ReticleActionCircleButton
import com.reticle.app.ui.components.ReticleLogoLockup
import com.reticle.app.ui.components.ReticlePrimaryPillButton
import com.reticle.app.ui.components.ReticleTextAction
import com.reticle.app.ui.components.SettingsSliderGlyph
import com.reticle.app.ui.components.WheelSpecs
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlin.math.roundToInt

enum class PrimaryActionKind {
    CONNECT,
    START,
    STOP,
    WAIT,
    RESET,
}

@Immutable
data class SessionScreenUiState(
    val isConnected: Boolean,
    val isNetworkInterrupted: Boolean,
    val isCameraReady: Boolean,
    val cameraChipLabel: String = "α7 II",
    val wifiSsid: String = "",
    val cameraReadinessLabel: String = "Offline",
    val rawConfirmed: Boolean = false,
    val mode: CaptureMode = CaptureMode.INTERVAL,
    val autoRefillImmediate: Boolean = true,
    val configuredFrames: Int = 120,
    val configuredIntervalTenths: Int = 50,
    val serviceState: ForegroundServiceState = ForegroundServiceState.STOPPED,
    val session: SessionSnapshot = SessionSnapshot(),
    val settingsOpen: Boolean = false,
    val cameraMenuOpen: Boolean = false,
    val detailsExpanded: Boolean = false,
    val hideHeaderLogoForOpening: Boolean = false,
    val previewActiveWheelId: String? = null,
    val previewDialPhaseOverride: Float? = null,
    val previewDialStatusOverride: String? = null,
) {
    val isSessionActive: Boolean
        get() = serviceState != ForegroundServiceState.STOPPED

    val isStopping: Boolean
        get() = serviceState == ForegroundServiceState.STOPPING

    val isTerminalVisible: Boolean
        get() = !isSessionActive && session.sessionId.isNotEmpty() && session.isTerminal

    val editsEnabled: Boolean
        get() = !isSessionActive && !isTerminalVisible

    val dialFinalized: Int
        get() = if (isSessionActive || isTerminalVisible) session.finalizedFrames else 0

    val dialTarget: Int
        get() = if (isSessionActive || isTerminalVisible) {
            session.targetFrames.coerceAtLeast(1)
        } else {
            configuredFrames.coerceAtLeast(1)
        }

    val primaryAction: PrimaryActionKind
        get() = when {
            isStopping -> PrimaryActionKind.WAIT
            isSessionActive -> PrimaryActionKind.STOP
            isTerminalVisible -> PrimaryActionKind.RESET
            !isConnected -> PrimaryActionKind.CONNECT
            else -> PrimaryActionKind.START
        }

    val primaryActionLabel: String
        get() = when (primaryAction) {
            PrimaryActionKind.CONNECT -> "Connect"
            PrimaryActionKind.START -> "Start"
            PrimaryActionKind.STOP -> "Stop"
            PrimaryActionKind.WAIT -> "Wait"
            PrimaryActionKind.RESET -> "Reset"
        }

    val dialStatusText: String
        get() {
            previewDialStatusOverride?.let { return it }
            return when {
                isStopping -> "Stopping..."
                session.isAwaitingUser && isSessionActive -> "Action needed"
                (session.isRecovering || isNetworkInterrupted) && isSessionActive -> "Reconnecting..."
                isSessionActive && session.sessionState == "INITIALIZING" -> "Starting..."
                isSessionActive && session.mode == CaptureMode.IMMEDIATE -> {
                    when (session.engineState) {
                        "CAPTURING" -> "Capturing..."
                        "WAITING_READY" -> "Waiting..."
                        else -> if (autoRefillImmediate) "Capturing..." else "Ready · tap shot"
                    }
                }
                isSessionActive && session.engineState == "WAITING_READY" -> "0.0s · Waiting"
                isSessionActive -> "Capturing..."
                isTerminalVisible && session.sessionState == "COMPLETED" -> "Complete"
                isTerminalVisible -> "Stopped"
                !isConnected -> "Offline"
                isCameraReady -> "Ready"
                else -> cameraReadinessLabel
            }
        }
}

/**
 * Primary session screen (`08`, `11`–`21`, `28`) with anchored `CameraPopover` (`09`, `10`).
 *
 * Strictly renders from immutable [SessionScreenUiState] and delegates all mutations
 * through callbacks; zero capture side effects on recomposition or animation completion.
 */
@Composable
fun SessionScreen(
    state: SessionScreenUiState,
    onOpenPairing: () -> Unit,
    onToggleCameraMenu: () -> Unit,
    onDismissCameraMenu: () -> Unit,
    onToggleRawConfirmed: (Boolean) -> Unit,
    onDisconnectCamera: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleDetails: (Boolean) -> Unit,
    onSelectMode: (CaptureMode, Boolean) -> Unit,
    onFramesCommitted: (Int) -> Unit,
    onIntervalTenthsCommitted: (Int) -> Unit,
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    onResetFinished: () -> Unit,
    onTriggerManualImmediateShot: () -> Unit,
    onAuthorizeReconnect: () -> Unit,
    onAuthorizeTerminate: () -> Unit,
    modifier: Modifier = Modifier,
    nowProvider: (() -> Long)? = null,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current

    // Local wheel interaction state (ephemeral drag/preview timers stay strictly local)
    var activeWheelId by remember { mutableStateOf(state.previewActiveWheelId) }
    var previewEpoch by remember { mutableIntStateOf(0) }
    var framesMoving by remember { mutableStateOf(false) }
    var intervalMoving by remember { mutableStateOf(false) }
    val anyWheelUnsettled = framesMoving || intervalMoving

    var modeDropdownOpen by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            val fontScale = LocalDensity.current.fontScale
            val compactHeight = maxHeight < 650.dp || fontScale > 1.25f
            val dialSize = when {
                maxHeight < 600.dp && fontScale > 1.25f -> 184.dp
                maxHeight < 600.dp -> 212.dp
                maxHeight < 680.dp || fontScale > 1.35f -> 244.dp
                else -> 292.dp
            }
            val primaryDiameter = if (maxHeight < 600.dp) 76.dp else 86.dp

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(if (compactHeight) 8.dp else 14.dp))

                // 1. Header (`ReticleHeader`)
                ReticleHeader(
                    isConnected = state.isConnected,
                    showStatusDot = state.isConnected && !state.isNetworkInterrupted && !state.session.isRecovering,
                    cameraChipLabel = state.cameraChipLabel,
                    cameraMenuOpen = state.cameraMenuOpen,
                    settingsOpen = state.settingsOpen,
                    hideLogo = state.hideHeaderLogoForOpening,
                    onCameraChipClick = {
                        if (state.isConnected) onToggleCameraMenu() else onOpenPairing()
                    },
                    onSettingsClick = onOpenSettings,
                )

                Spacer(modifier = Modifier.weight(1f, fill = true))

                // 2. Central circular dial (`ProgressDial`)
                ProgressDial(
                    finalizedFrames = state.dialFinalized,
                    targetFrames = state.dialTarget,
                    statusLabel = state.dialStatusText,
                    mode = if (state.isSessionActive || state.isTerminalVisible) state.session.mode else state.mode,
                    isRunning = state.isSessionActive && state.session.sessionState == "RUNNING" && !state.session.isRecovering && !state.isStopping,
                    intervalSeconds = state.session.intervalSeconds ?: WheelSpecs.tenthsToSeconds(state.configuredIntervalTenths),
                    nextSlotDeadlineElapsedMs = state.session.nextSlotDeadlineElapsedMs,
                    diameter = dialSize,
                    staticHandPhaseOverride = state.previewDialPhaseOverride,
                    nowProvider = nowProvider ?: {
                        try {
                            android.os.SystemClock.elapsedRealtime()
                        } catch (_: Throwable) {
                            System.nanoTime() / 1_000_000L
                        }
                    },
                )

                Spacer(modifier = Modifier.height(if (compactHeight) 14.dp else 24.dp))

                // 3. Details handle + ModeSelector / Session details (`15`)
                DetailsHandleAndInfoBand(
                    detailsExpanded = state.detailsExpanded,
                    mode = state.mode,
                    autoRefillImmediate = state.autoRefillImmediate,
                    editsEnabled = state.editsEnabled,
                    session = state.session,
                    isSessionActiveOrTerminal = state.isSessionActive || state.isTerminalVisible,
                    modeDropdownOpen = modeDropdownOpen,
                    onToggleDetails = onToggleDetails,
                    onOpenModeDropdown = { if (state.editsEnabled) modeDropdownOpen = true },
                    onDismissModeDropdown = { modeDropdownOpen = false },
                    onSelectMode = { mode, autoRefill ->
                        modeDropdownOpen = false
                        onSelectMode(mode, autoRefill)
                    },
                )

                // Manual immediate trigger pill (only when active in manual immediate mode)
                if (state.isSessionActive &&
                    state.session.mode == CaptureMode.IMMEDIATE &&
                    !state.autoRefillImmediate &&
                    !state.isStopping &&
                    !state.session.isAwaitingUser
                ) {
                    Spacer(modifier = Modifier.height(6.dp))
                    ReticleTextAction(
                        text = "Trigger shot",
                        color = colors.accent,
                        onClick = onTriggerManualImmediateShot,
                    )
                }

                // Live intervention controls when recovery exhausted or critical fault requires user decision
                state.session.intervention?.takeIf { state.isSessionActive && state.session.isAwaitingUser }?.let { req ->
                    Spacer(modifier = Modifier.height(10.dp))
                    LiveInterventionStrip(
                        reason = req.reason,
                        critical = req.critical,
                        onReconnect = onAuthorizeReconnect,
                        onTerminate = onAuthorizeTerminate,
                    )
                }

                Spacer(modifier = Modifier.weight(1f, fill = true))

                // 4. Bottom control deck: Frames wheel | Interval wheel | Circular Primary Action
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = if (compactHeight) 14.dp else 26.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    MechanicalWheel(
                        wheelId = "frames",
                        label = "Frames",
                        selectedIndex = state.configuredFrames,
                        minIndex = WheelSpecs.MIN_FRAMES,
                        maxIndex = WheelSpecs.MAX_FRAMES,
                        formatValue = WheelSpecs::formatFrames,
                        activeWheelId = activeWheelId,
                        previewEpoch = previewEpoch,
                        enabled = state.editsEnabled,
                        onActivate = { id ->
                            activeWheelId = id
                            previewEpoch++
                        },
                        onMovingChange = { moving -> framesMoving = moving },
                        onCommitIndex = onFramesCommitted,
                        parseExactInput = { raw ->
                            raw.trim().toIntOrNull()?.takeIf { it in WheelSpecs.MIN_FRAMES..WheelSpecs.MAX_FRAMES }
                        },
                        forcePreviewVisibleForScreenshot = state.previewActiveWheelId == "frames",
                    )

                    MechanicalWheel(
                        wheelId = "interval",
                        label = "Interval",
                        selectedIndex = state.configuredIntervalTenths,
                        minIndex = WheelSpecs.MIN_INTERVAL_TENTHS,
                        maxIndex = WheelSpecs.MAX_INTERVAL_TENTHS,
                        formatValue = WheelSpecs::formatIntervalTenths,
                        activeWheelId = activeWheelId,
                        previewEpoch = previewEpoch,
                        enabled = state.editsEnabled && state.mode == CaptureMode.INTERVAL,
                        inactiveDisplayText = if (state.mode == CaptureMode.IMMEDIATE) "—" else null,
                        onActivate = { id ->
                            activeWheelId = id
                            previewEpoch++
                        },
                        onMovingChange = { moving -> intervalMoving = moving },
                        onCommitIndex = onIntervalTenthsCommitted,
                        parseExactInput = { raw ->
                            raw.trim().toDoubleOrNull()?.let { sec ->
                                if (sec > 0.0) WheelSpecs.secondsToTenths(sec) else null
                            }
                        },
                        forcePreviewVisibleForScreenshot = state.previewActiveWheelId == "interval",
                    )

                    val primaryEnabled = when (state.primaryAction) {
                        PrimaryActionKind.WAIT -> false
                        PrimaryActionKind.START -> !anyWheelUnsettled && state.isCameraReady
                        else -> true
                    }

                    ReticleActionCircleButton(
                        label = state.primaryActionLabel,
                        diameter = primaryDiameter,
                        enabled = primaryEnabled,
                        onClick = {
                            when (state.primaryAction) {
                                PrimaryActionKind.CONNECT -> onOpenPairing()
                                PrimaryActionKind.START -> {
                                    // Contract 09: Start while RAW unconfirmed opens Camera menu without starting.
                                    if (!state.rawConfirmed) {
                                        onToggleCameraMenu()
                                    } else {
                                        onStartCapture()
                                    }
                                }
                                PrimaryActionKind.STOP -> onStopCapture()
                                PrimaryActionKind.WAIT -> Unit
                                PrimaryActionKind.RESET -> onResetFinished()
                            }
                        },
                    )
                }
            }
        }

        // Anchored camera glass popover (`09`, `10`)
        CameraPopoverOverlay(
            visible = state.cameraMenuOpen && state.isConnected,
            cameraChipLabel = state.cameraChipLabel,
            showStatusDot = state.isConnected && !state.isNetworkInterrupted && !state.session.isRecovering,
            wifiDisplayName = state.wifiSsid,
            cameraReadinessLabel = state.cameraReadinessLabel,
            rawConfirmed = state.rawConfirmed,
            controlsLocked = state.isSessionActive,
            onToggleRawConfirmed = onToggleRawConfirmed,
            onDisconnect = onDisconnectCamera,
            onDismiss = onDismissCameraMenu,
        )
    }
}

@Composable
private fun ReticleHeader(
    isConnected: Boolean,
    showStatusDot: Boolean,
    cameraChipLabel: String,
    cameraMenuOpen: Boolean,
    settingsOpen: Boolean,
    hideLogo: Boolean,
    onCameraChipClick: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (cameraMenuOpen) 180f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 220 else 0),
        label = "camera chevron",
    )

    val chipAlpha by animateFloatAsState(
        targetValue = if (cameraMenuOpen && isConnected) 0f else 1f,
        animationSpec = tween(durationMillis = if (motionEnabled) 200 else 0),
        label = "camera chip alpha",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(modifier = Modifier.graphicsLayer { alpha = if (hideLogo) 0f else 1f }) {
            ReticleLogoLockup(
                markSize = 26.dp,
                wordmarkSize = 23.sp,
                spacing = 8.dp,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Camera status chip (`Offline` or `• α7 II ⌄`); cleared while expanded in popover
            Row(
                modifier = Modifier
                    .graphicsLayer { alpha = chipAlpha }
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = !cameraMenuOpen, role = Role.Button, onClick = onCameraChipClick)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
                    .semantics {
                        contentDescription = if (isConnected) "Camera menu $cameraChipLabel" else "Offline, tap to connect camera"
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (isConnected) {
                    if (showStatusDot) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(colors.accent),
                        )
                    }
                    Text(
                        text = cameraChipLabel,
                        color = colors.ink,
                        fontFamily = ReticleFontFamily,
                        fontSize = 15.sp,
                    )
                    Text(
                        text = "⌄",
                        color = colors.ink,
                        fontSize = 15.sp,
                        modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
                    )
                } else {
                    Text(
                        text = "Offline",
                        color = colors.ink,
                        fontFamily = ReticleFontFamily,
                        fontSize = 15.sp,
                    )
                }
            }

            // Settings animated slider glyph (`48 dp` target)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onSettingsClick)
                    .semantics { contentDescription = "Settings" },
                contentAlignment = Alignment.Center,
            ) {
                SettingsSliderGlyph(
                    settingsOpen = settingsOpen,
                    size = 22.dp,
                )
            }
        }
    }
}

@Composable
private fun DetailsHandleAndInfoBand(
    detailsExpanded: Boolean,
    mode: CaptureMode,
    autoRefillImmediate: Boolean,
    editsEnabled: Boolean,
    session: SessionSnapshot,
    isSessionActiveOrTerminal: Boolean,
    modeDropdownOpen: Boolean,
    onToggleDetails: (Boolean) -> Unit,
    onOpenModeDropdown: () -> Unit,
    onDismissModeDropdown: () -> Unit,
    onSelectMode: (CaptureMode, Boolean) -> Unit,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    var dragAccum by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Swipeable & tappable handle (`15 · Session details`)
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 96.dp, minHeight = 32.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(
                    role = Role.Button,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onToggleDetails(!detailsExpanded) },
                )
                .pointerInput(detailsExpanded) {
                    detectVerticalDragGestures(
                        onDragStart = { dragAccum = 0f },
                        onVerticalDrag = { change, dy ->
                            change.consume()
                            dragAccum += dy
                        },
                        onDragEnd = {
                            if (dragAccum < -18f && !detailsExpanded) {
                                onToggleDetails(true)
                            } else if (dragAccum > 18f && detailsExpanded) {
                                onToggleDetails(false)
                            }
                        },
                    )
                }
                .semantics {
                    contentDescription = if (detailsExpanded) "Collapse session details" else "Expand session details"
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(colors.mutedInk.copy(alpha = 0.55f)),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        AnimatedContent(
            targetState = detailsExpanded,
            transitionSpec = {
                val dur = if (motionEnabled) 220 else 0
                fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
            },
            label = "details band",
        ) { expanded ->
            if (expanded) {
                val ack = if (isSessionActiveOrTerminal) session.acknowledged else 0
                val fail = if (isSessionActiveOrTerminal) session.failed else 0
                val unc = if (isSessionActiveOrTerminal) session.ambiguous else 0
                val elapsedText = formatMmSs(if (isSessionActiveOrTerminal) session.elapsedSeconds else 0.0)
                val etaSeconds = if (isSessionActiveOrTerminal) session.estimatedRemainingSeconds else null
                val timingLine = if (etaSeconds != null && etaSeconds > 0.5) {
                    "$elapsedText elapsed · ~${formatMmSs(etaSeconds)} left"
                } else {
                    "$elapsedText elapsed"
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "$ack acknowledged · $fail failed · $unc uncertain",
                        color = colors.ink,
                        fontFamily = ReticleFontFamily,
                        fontSize = 13.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = timingLine,
                        color = colors.secondaryInk,
                        fontFamily = ReticleFontFamily,
                        fontSize = 13.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                Box(contentAlignment = Alignment.Center) {
                    val modeLabel = when {
                        mode == CaptureMode.INTERVAL -> "Interval"
                        autoRefillImmediate -> "Immediate"
                        else -> "Immediate · Manual"
                    }
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(
                                enabled = editsEnabled,
                                role = Role.Button,
                                onClick = onOpenModeDropdown,
                            )
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = modeLabel,
                            color = if (editsEnabled) colors.ink else colors.secondaryInk,
                            fontFamily = ReticleFontFamily,
                            fontSize = 15.sp,
                        )
                        Text(
                            text = "⌄",
                            color = if (editsEnabled) colors.ink else colors.secondaryInk,
                            fontSize = 15.sp,
                        )
                    }

                    DropdownMenu(
                        expanded = modeDropdownOpen,
                        onDismissRequest = onDismissModeDropdown,
                        containerColor = colors.background,
                    ) {
                        DropdownMenuItem(
                            text = { Text("Interval", color = colors.ink, fontFamily = ReticleFontFamily) },
                            onClick = { onSelectMode(CaptureMode.INTERVAL, true) },
                        )
                        DropdownMenuItem(
                            text = { Text("Immediate", color = colors.ink, fontFamily = ReticleFontFamily) },
                            onClick = { onSelectMode(CaptureMode.IMMEDIATE, true) },
                        )
                        DropdownMenuItem(
                            text = { Text("Immediate (Manual)", color = colors.ink, fontFamily = ReticleFontFamily) },
                            onClick = { onSelectMode(CaptureMode.IMMEDIATE, false) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveInterventionStrip(
    reason: String,
    critical: Boolean,
    onReconnect: () -> Unit,
    onTerminate: () -> Unit,
) {
    val colors = LocalReticleColors.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceRow)
            .border(1.dp, colors.accent.copy(alpha = 0.35f), shape)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (critical) "Action required" else "Reconnect camera?",
            color = colors.ink,
            fontFamily = ReticleFontFamily,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = reason,
            color = colors.secondaryInk,
            fontFamily = ReticleFontFamily,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReticlePrimaryPillButton(
                text = "Reconnect",
                onClick = onReconnect,
                modifier = Modifier.weight(1f),
            )
            ReticleTextAction(
                text = "End",
                onClick = onTerminate,
            )
        }
    }
}

fun formatMmSs(seconds: Double): String {
    val total = seconds.roundToInt().coerceAtLeast(0)
    val mins = total / 60
    val secs = total % 60
    return "%02d:%02d".format(mins, secs)
}
