package com.reticle.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.ui.components.ControlFocus
import com.reticle.app.ui.components.DialPhaseMath
import com.reticle.app.ui.components.FocusOutline
import com.reticle.app.ui.components.glassFilter
import com.reticle.app.ui.components.LocalControlFocus
import com.reticle.app.ui.components.MechanicalWheel
import com.reticle.app.ui.components.ProgressDial
import com.reticle.app.ui.components.ReticleActionCircleButton
import com.reticle.app.ui.components.ReticleLogoLockup
import com.reticle.app.ui.components.ReticlePrimaryPillButton
import com.reticle.app.ui.components.ReticleTextAction
import com.reticle.app.ui.components.SettingsSliderGlyph
import com.reticle.app.ui.components.WheelSpecs
import com.reticle.app.ui.components.controlFocus
import com.reticle.app.ui.components.rememberReticleHaptics
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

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
    val modelName: String = "",
    val wifiSsid: String = "",
    val cameraReadinessLabel: String = "Offline",
    val batteryPercent: Int? = null,
    val batteryStatus: String? = null,
    val formatLabel: String = "—",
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
    val debugExpanded: Boolean = false,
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
            previewDialStatusOverride?.takeUnless { it.endsWith("s") }?.let { return it }
            return when {
                isStopping -> "Stopping..."
                session.isAwaitingUser && isSessionActive -> "Action needed"
                (session.isRecovering || isNetworkInterrupted) && isSessionActive -> "Reconnecting..."
                isSessionActive && session.sessionState == "INITIALIZING" -> "Starting..."
                isSessionActive && session.mode == CaptureMode.IMMEDIATE -> {
                    when (session.engineState) {
                        "CAPTURING" -> "Capturing"
                        "WAITING_READY" -> "Waiting..."
                        else -> if (autoRefillImmediate) "Capturing" else "Ready · tap shot"
                    }
                }
                isSessionActive && session.engineState == "WAITING_READY" -> "0.0s · Waiting"
                isSessionActive -> "Capturing"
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
    offlineMenu: @Composable () -> Unit = {},
    cameraControls: @Composable () -> Unit = {},
    debugPanel: @Composable () -> Unit = {},
    onDetailLevel: ((Int) -> Unit)? = null,
    controlsBusy: Boolean = false,
    predictivePopupDismissProgress: Float = 0f,
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()

    // Local wheel interaction state (ephemeral drag/preview timers stay strictly local)
    var activeWheelId by remember { mutableStateOf(state.previewActiveWheelId) }
    var previewEpoch by remember { mutableIntStateOf(0) }
    var framesMoving by remember { mutableStateOf(false) }
    var intervalMoving by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    val anyWheelUnsettled = framesMoving || intervalMoving

    val now = nowProvider ?: android.os.SystemClock::elapsedRealtime
    val session = state.session
    val intervalRunning = state.isSessionActive && session.sessionState == "RUNNING" &&
        !session.isRecovering && !state.isStopping && !session.isAwaitingUser && !state.isNetworkInterrupted
    val deadline = session.nextSlotDeadlineElapsedMs.takeIf { intervalRunning && session.mode == CaptureMode.INTERVAL }
    val expanded = state.detailsExpanded
    val needsRaw = state.editsEnabled && state.isConnected && state.isCameraReady && !state.rawConfirmed
    val parentFocus = LocalControlFocus.current
    val localFocus = remember { ControlFocus() }
    val focus = parentFocus ?: localFocus
    CompositionLocalProvider(LocalControlFocus provides focus) {
        BoxWithConstraints(modifier.fillMaxSize().glassFilter(if (editorOpen) 5.dp else 0.dp).background(colors.background)
            .padding(WindowInsets.statusBars.asPaddingValues())
            .padding(WindowInsets.navigationBars.asPaddingValues())) {
            val compact = maxHeight < 570.dp
            val deckHeight = if (compact) 120.dp else 144.dp
            val diameter = minOf(124.dp, (maxWidth - 28.dp) * (1.3f / 3.3f) - 12.dp, deckHeight - 12.dp)
            val bottom = maxOf(0.dp, 38.dp - with(LocalDensity.current) {
                WindowInsets.navigationBars.getBottom(this).toDp()
            })
            val landscape = maxHeight < 440.dp
            val panel = Modifier.fillMaxSize().padding(bottom = if (compact) 0.dp else bottom)
            val backdrop = rememberGraphicsLayer()
            val menuVisible = state.cameraMenuOpen
            val surface = if (menuVisible) panel.clearAndSetSemantics { }.drawWithContent {
                backdrop.record { this@drawWithContent.drawContent() }
                drawLayer(backdrop)
            } else if (state.hideHeaderLogoForOpening) panel.clearAndSetSemantics { } else panel
            Column(surface) {
                Row(Modifier.fillMaxWidth().height(65.dp).padding(start = 20.dp, top = 10.dp, end = 11.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).graphicsLayer { alpha = if (state.hideHeaderLogoForOpening) 0f else 1f }) {
                        ReticleLogoLockup(markSize = 36.dp, wordmarkSize = 26.sp, spacing = 8.dp)
                    }
                    Spacer(Modifier.width(82.dp))
                    Box(Modifier.size(48.dp).controlFocus().clickable(role = Role.Button) {
                        haptics.button()
                        onOpenSettings()
                    }
                        .semantics { contentDescription = "Settings" }, contentAlignment = Alignment.Center) {
                        SettingsSliderGlyph(settingsOpen = state.settingsOpen, size = 23.dp)
                    }
                }
                val showExtra = expanded || session.isAwaitingUser && state.isSessionActive || landscape
                val scroll = showExtra && (compact || LocalDensity.current.fontScale > 1.3f)
                val level = if (state.debugExpanded) 2 else if (expanded) 1 else 0
                fun applyDetailLevel(next: Int) {
                    val clamped = next.coerceIn(0, 2)
                    if (clamped != level) haptics.button()
                    if (onDetailLevel != null) onDetailLevel(clamped) else onToggleDetails(clamped > 0)
                }
                Column(Modifier.weight(1f).fillMaxWidth().then(
                    if (scroll)
                        Modifier.verticalScroll(rememberScrollState()) else Modifier
                )) {
                    key(session.sessionId) {
                        // Home screen vertical swipe gesture also works directly on the circular progress dial.
                        val dialSwipeModifier = Modifier.pointerInput(level) {
                            var distance = 0f
                            detectVerticalDragGestures(
                                onDragStart = { distance = 0f },
                                onVerticalDrag = { change, dy ->
                                    change.consume()
                                    distance += dy
                                },
                                onDragEnd = {
                                    if (kotlin.math.abs(distance) > 15.dp.toPx()) {
                                        applyDetailLevel(level + if (distance < 0) 1 else -1)
                                    }
                                },
                            )
                        }
                        ProgressDial(
                            finalizedFrames = state.dialFinalized,
                            targetFrames = state.dialTarget,
                            statusLabel = if (needsRaw) "RAW confirmation required" else state.dialStatusText,
                            mode = if (state.editsEnabled) state.mode else session.mode,
                            isRunning = intervalRunning,
                            intervalSeconds = session.intervalSeconds,
                            nextSlotDeadlineElapsedMs = deadline,
                            staticHandPhaseOverride = state.previewDialPhaseOverride.takeIf { intervalRunning },
                            nowProvider = now,
                            sessionVisible = !state.editsEnabled,
                            showCountdown = false,
                            modifier = (if (scroll) Modifier.height(180.dp) else Modifier.weight(1f))
                                .then(dialSwipeModifier),
                        )
                    }
                    DetailsHandle(level, ::applyDetailLevel)
                    AnimatedVisibility(expanded,
                        enter = expandVertically(tween(if (motionEnabled) 220 else 0)) + fadeIn(tween(if (motionEnabled) 220 else 0)),
                        exit = shrinkVertically(tween(if (motionEnabled) 220 else 0)) + fadeOut(tween(if (motionEnabled) 180 else 0))) {
                        Column(Modifier.heightIn(max = 330.dp)
                            .verticalScroll(rememberScrollState())) {
                            SessionMetrics(state)
                            val duration = if (motionEnabled) 220 else 0
                            AnimatedVisibility(
                                visible = state.debugExpanded,
                                enter = expandVertically(tween(duration), expandFrom = Alignment.Top) + fadeIn(tween(duration)),
                                exit = shrinkVertically(tween(duration), shrinkTowards = Alignment.Top) + fadeOut(tween(duration)),
                            ) { Column(Modifier.padding(horizontal = 20.dp)) { debugPanel() } }
                        }
                    }
                    if (state.editsEnabled) {
                        Row(Modifier.padding(horizontal = 14.dp).fillMaxWidth().height(48.dp)) {
                            listOf(CaptureMode.INTERVAL, CaptureMode.IMMEDIATE).forEach { mode ->
                                val active = mode == state.mode
                                Row(Modifier.weight(1f).fillMaxSize().controlFocus().selectable(
                                    selected = active, enabled = !anyWheelUnsettled, role = Role.Tab,
                                    onClick = {
                                        haptics.button()
                                        onSelectMode(mode, state.autoRefillImmediate)
                                    }),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                    Text(if (mode == CaptureMode.INTERVAL) "Interval" else "Immediate",
                                        color = if (active) colors.ink else colors.secondaryInk, fontSize = 14.sp,
                                        fontFamily = ReticleFontFamily, letterSpacing = (-.3).sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
                                    if (active) {
                                        Spacer(Modifier.width(7.dp))
                                        Box(Modifier.size(5.dp).background(colors.accent, CircleShape))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    if (state.isSessionActive && session.mode == CaptureMode.IMMEDIATE &&
                        !state.autoRefillImmediate && !state.isStopping && !session.isAwaitingUser) {
                        ReticleTextAction("Queue shot", onTriggerManualImmediateShot, color = colors.accent)
                    }
                    session.intervention?.takeIf { state.isSessionActive && session.isAwaitingUser }?.let {
                        LiveInterventionStrip(it.reason, it.critical, onAuthorizeReconnect, onAuthorizeTerminate)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(deckHeight),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!state.editsEnabled) {
                        LiveMetrics(state, deadline, now, Modifier.weight(2f))
                    } else {
                        MechanicalWheel(
                            wheelId = "frames",
                            modifier = Modifier.weight(1f),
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
                            onEditorVisibilityChange = { editorOpen = it },
                            parseExactInput = { raw ->
                                raw.trim().toIntOrNull()?.takeIf { it in WheelSpecs.MIN_FRAMES..WheelSpecs.MAX_FRAMES }
                            },
                            forcePreviewVisibleForScreenshot = state.previewActiveWheelId == "frames",
                        )

                        if (state.mode == CaptureMode.IMMEDIATE) {
                            ValueCell(
                                label = "Queue",
                                value = if (state.autoRefillImmediate) "Auto" else "Tap",
                                modifier = Modifier.weight(1f).controlFocus().clickable {
                                    haptics.toggle(!state.autoRefillImmediate)
                                    onSelectMode(CaptureMode.IMMEDIATE, !state.autoRefillImmediate)
                                },
                                centered = true,
                            )
                        } else {
                            MechanicalWheel(
                                wheelId = "interval",
                                modifier = Modifier.weight(1f),
                                label = "Interval",
                                selectedIndex = state.configuredIntervalTenths,
                                minIndex = WheelSpecs.MIN_INTERVAL_TENTHS,
                                maxIndex = WheelSpecs.MAX_INTERVAL_TENTHS,
                                formatValue = WheelSpecs::formatIntervalTenths,
                                activeWheelId = activeWheelId,
                                previewEpoch = previewEpoch,
                                enabled = state.editsEnabled && state.mode == CaptureMode.INTERVAL,
                                onActivate = { id ->
                                    activeWheelId = id
                                    previewEpoch++
                                },
                                onMovingChange = { moving -> intervalMoving = moving },
                                onCommitIndex = onIntervalTenthsCommitted,
                                onEditorVisibilityChange = { editorOpen = it },
                                parseExactInput = WheelSpecs::parseIntervalTenths,
                                forcePreviewVisibleForScreenshot = state.previewActiveWheelId == "interval",
                            )

                        }
                    }

                    val primaryEnabled = when (state.primaryAction) {
                        PrimaryActionKind.WAIT -> false
                        PrimaryActionKind.START -> !anyWheelUnsettled && state.isCameraReady && !controlsBusy
                        else -> true
                    }

                    ReticleActionCircleButton(
                        label = state.primaryActionLabel,
                        diameter = diameter,
                        modifier = Modifier.weight(1.3f),
                        kind = state.primaryAction,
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
                if (needsRaw) {
                    Box(Modifier.fillMaxWidth().height(48.dp).clickable {
                        haptics.button()
                        onToggleCameraMenu()
                    },
                        contentAlignment = Alignment.Center) {
                        Text("Confirm RAW in ${state.cameraChipLabel} ↗", color = colors.accent, fontSize = 12.sp)
                    }
                }
            }
            CameraPopoverOverlay(
                state, backdrop, onOpenPairing, onToggleCameraMenu, onDismissCameraMenu,
                onToggleRawConfirmed, onDisconnectCamera, offlineMenu, cameraControls, controlsBusy,
                predictiveDismissProgress = predictivePopupDismissProgress,
            )
            if (parentFocus == null) {
                FocusOutline(focus)
            }
        }
    }
}

@Composable
private fun DetailsHandle(level: Int, toggle: (Int) -> Unit) {
    val colors = LocalReticleColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val hover by interaction.collectIsHoveredAsState()
    val progress by animateFloatAsState(if (pressed || hover) 1f else 0f,
        tween(if (LocalMotionEnabled.current) 250 else 0), label = "Details grip")
    Box(Modifier.fillMaxWidth().height(48.dp)
        .clickable(interactionSource = interaction, indication = null) { toggle((level + 1) % 3) }
        .pointerInput(level) {
            var distance = 0f
            detectVerticalDragGestures(
                onDragStart = { distance = 0f },
                onVerticalDrag = { change, dy -> change.consume(); distance += dy },
                onDragEnd = { if (kotlin.math.abs(distance) > 15.dp.toPx()) toggle((level + if (distance < 0) 1 else -1).coerceIn(0, 2)) },
            )
        }.semantics { contentDescription = when (level) {
                0 -> "Expand session details"
                1 -> "Show debug details"
                else -> "Collapse session details"
            } },
        contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { translationY = 3.dp.toPx() }.width((48 + 20 * progress).dp).height(4.dp)
            .background(colors.ink.copy(alpha = .25f + .45f * progress), CircleShape))
    }
}

@Composable
private fun SessionMetrics(state: SessionScreenUiState) {
    val colors = LocalReticleColors.current
    val session = if (state.editsEnabled) SessionSnapshot() else state.session
    val resolvedFormat = when {
        state.formatLabel != "—" && state.formatLabel.isNotBlank() -> state.formatLabel
        state.rawConfirmed -> "RAW"
        else -> "—"
    }
    val items = listOf("Acknowledged" to session.acknowledged, "Failed" to session.failed,
        "Ambiguous" to session.ambiguous, "Remaining" to (state.dialTarget - state.dialFinalized).coerceAtLeast(0),
        "Recoveries" to session.recoveryEpisodes, "Format" to resolvedFormat)
    Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)) {
        items.chunked(3).forEach { group ->
            Row(Modifier.fillMaxWidth()) {
                group.forEach { (name, value) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(name, fontSize = 11.sp, lineHeight = 14.sp, color = colors.secondaryInk)
                        Spacer(Modifier.height(4.dp))
                        val issue = (name == "Failed" || name == "Ambiguous") && value != 0
                        val text = value.toString()
                        val fontSize = if (text.length >= 7) 15.sp else if (text.length >= 5) 18.sp else 22.sp
                        Text(text, fontSize = fontSize, letterSpacing = (-0.6).sp, fontWeight = FontWeight.Medium,
                            color = if (issue) colors.accent else colors.ink, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveMetrics(state: SessionScreenUiState, deadline: Long?, now: () -> Long, modifier: Modifier) {
    val session = state.session
    var left by remember(deadline) { mutableStateOf(DialPhaseMath.remainingMs(deadline, now())) }
    LaunchedEffect(deadline) {
        while (left > 0) {
            delay(minOf(100L, left))
            left = DialPhaseMath.remainingMs(deadline, now())
        }
    }
    val next = when {
        deadline != null -> DialPhaseMath.formatCountdownSeconds(left)
        state.isTerminalVisible || state.isStopping -> "—"
        state.previewDialStatusOverride?.endsWith("s") == true -> state.previewDialStatusOverride
        session.mode == CaptureMode.IMMEDIATE && !state.autoRefillImmediate -> "Tap"
        else -> "—"
    }
    Column(modifier) {
        Row(Modifier.weight(1f)) {
            ElapsedCell(session, now, Modifier.weight(1f))
            ValueCell("Est. left", session.estimatedRemainingSeconds?.takeUnless { state.isTerminalVisible }
                ?.let(::formatMmSs) ?: "—", Modifier.weight(1f))
        }
        Row(Modifier.weight(1f)) {
            ValueCell("Next in", next, Modifier.weight(1f))
            ValueCell("Left", (state.dialTarget - state.dialFinalized).coerceAtLeast(0).toString(), Modifier.weight(1f))
        }
    }
}

@Composable
private fun ElapsedCell(session: SessionSnapshot, now: () -> Long, modifier: Modifier) {
    val start = session.startedElapsedMs
    if (start == null || session.isTerminal) {
        ValueCell("Elapsed", formatMmSs(kotlin.math.floor(session.elapsedSeconds)), modifier)
        return
    }
    var seconds by remember(session.sessionId, start) {
        mutableStateOf((now() - start).coerceAtLeast(0L) / 1000L)
    }
    LaunchedEffect(session.sessionId, start) {
        while (true) {
            val elapsed = (now() - start).coerceAtLeast(0L)
            seconds = elapsed / 1000L
            delay(1000L - elapsed % 1000L)
        }
    }
    ValueCell("Elapsed", formatMmSs(seconds.toDouble()), modifier)
}

@Composable
private fun ValueCell(label: String, value: String, modifier: Modifier, centered: Boolean = false) {
    val colors = LocalReticleColors.current
    BoxWithConstraints(
        modifier
            .fillMaxHeight()
            .then(if (centered) Modifier.padding(horizontal = 4.dp) else Modifier.padding(start = 13.dp)),
        contentAlignment = if (centered) Alignment.Center else Alignment.CenterStart,
    ) {
        val scale = LocalDensity.current.fontScale
        val maxFont = if (centered) 32f else 25f
        val font = minOf(maxFont, maxWidth.value / (.60f * value.length * scale), maxHeight.value / (2f * scale))
        Column(
            verticalArrangement = Arrangement.spacedBy(if (centered) 10.dp else 6.dp),
            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            val labelSize = minOf(10f, this@BoxWithConstraints.maxWidth.value / (label.length * .85f * scale))
            Text(
                label.uppercase(),
                color = colors.secondaryInk,
                fontSize = labelSize.sp,
                lineHeight = (labelSize * 1.2f).sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.15.sp,
                maxLines = 1,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            )
            Text(
                value,
                fontFamily = ReticleFontFamily,
                fontSize = font.sp,
                lineHeight = font.sp,
                letterSpacing = (-1).sp,
                fontWeight = FontWeight(450),
                color = colors.ink,
                maxLines = 1,
                textAlign = if (centered) TextAlign.Center else TextAlign.Start,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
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
