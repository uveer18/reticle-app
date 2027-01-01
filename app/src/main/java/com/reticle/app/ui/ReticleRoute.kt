package com.reticle.app.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reticle.app.ui.components.ControlFocus
import com.reticle.app.ui.components.FocusOutline
import com.reticle.app.ui.components.LocalControlFocus
import com.reticle.app.ui.components.rememberReticleHaptics
import kotlinx.coroutines.CancellationException
import com.reticle.app.BuildConfig
import com.reticle.app.diagnostics.DiagnosticEntry
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionSnapshot
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.InterruptedSessionProjection
import com.reticle.app.model.NotificationDeliveryStatus
import com.reticle.app.model.ResumeChecksProjection
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.ThemeMode
import com.reticle.app.pairing.QrScannerAvailability
import com.reticle.app.ui.components.WheelSpecs
import com.reticle.app.ui.screens.AppearanceScreen
import com.reticle.app.ui.screens.ConnectingScreen
import com.reticle.app.ui.screens.ConnectionFailedScreen
import com.reticle.app.ui.screens.CustomAccentScreen
import com.reticle.app.ui.screens.DiscardConfirmationScreen
import com.reticle.app.ui.screens.InterruptedSessionScreen
import com.reticle.app.ui.screens.ManualWifiScreen
import com.reticle.app.ui.screens.OpeningOverlay
import com.reticle.app.ui.screens.PairCameraScreen
import com.reticle.app.ui.screens.OfflineMenu
import com.reticle.app.ui.screens.ShootingScreen
import com.reticle.app.bridge.ShootingControls
import com.reticle.app.ui.screens.DiagnosticsScreen
import com.reticle.app.ui.screens.SettingLine
import com.reticle.app.ui.screens.SectionCaption
import androidx.compose.foundation.background
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.screens.PermissionNeededScreen
import com.reticle.app.ui.screens.ResumeChecksScreen
import com.reticle.app.ui.screens.ScanQrScreen
import com.reticle.app.ui.screens.SessionScreen
import com.reticle.app.ui.screens.SessionScreenUiState
import com.reticle.app.ui.screens.HistoryScreen
import com.reticle.app.service.HistoryEntry
import com.reticle.app.ui.screens.SettingsScreen
import com.reticle.app.ui.theme.LocalMotionEnabled

enum class PermissionPromptKind {
    NOTIFICATIONS,
    QR_SCANNER_OFFLINE,
}

sealed interface ReticleDestination {
    data object Session : ReticleDestination
    data object PairCamera : ReticleDestination
    data object ScanQr : ReticleDestination
    data object ManualWifi : ReticleDestination
    data class PermissionNeeded(val kind: PermissionPromptKind) : ReticleDestination
    data object Connecting : ReticleDestination
    data object ConnectionFailed : ReticleDestination
    data object RecoverySummary : ReticleDestination
    data object RecoveryChecks : ReticleDestination
    data object RecoveryDiscard : ReticleDestination
    data object Diagnostics : ReticleDestination
    data object Shooting : ReticleDestination
    data object History : ReticleDestination
    data object Settings : ReticleDestination
    data object Appearance : ReticleDestination
    data object CustomAccent : ReticleDestination
}

@Immutable
data class ReticleRouteUiState(
    val form: PrototypeFormState,
    val serviceState: ForegroundServiceState,
    val sessionSnapshot: SessionSnapshot,
    val connectionSnapshot: ConnectionSnapshot,
    val notificationStatus: NotificationDeliveryStatus,
    val qrAvailability: QrScannerAvailability,
    val preferences: AppearancePreferences,
    val diagnostics: RuntimeDiagnostics,
    val diagnosticEntries: List<DiagnosticEntry>,
    val interruptedSession: InterruptedSessionProjection?,
    val notificationPermissionPermanentlyDenied: Boolean,
)

/**
 * Single-activity Compose route wired to [MainViewModel] via `collectAsStateWithLifecycle`.
 *
 * Preserves Phase 3A ownership:
 * - Zero camera RPCs or capture side effects on composition, navigation, rotation, or animation.
 * - Back dismisses topmost local overlay first, keeping the active session untouched.
 */
@Composable
fun ReticleRoute(
    viewModel: MainViewModel,
    notificationPermissionPermanentlyDenied: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val form by viewModel.form.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val controls by viewModel.controls.collectAsStateWithLifecycle()
    val serviceState by viewModel.serviceState.collectAsStateWithLifecycle()
    val sessionSnapshot by viewModel.sessionSnapshot.collectAsStateWithLifecycle()
    val connectionSnapshot by viewModel.connectionSnapshot.collectAsStateWithLifecycle()
    val notificationStatus by viewModel.notificationStatus.collectAsStateWithLifecycle()
    val qrAvailability by viewModel.qrAvailability.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val diagnosticEntries by viewModel.diagnosticEntries.collectAsStateWithLifecycle()
    val interruptedSession by viewModel.interruptedSession.collectAsStateWithLifecycle()

    val routeState = ReticleRouteUiState(
        form = form,
        serviceState = serviceState,
        sessionSnapshot = sessionSnapshot,
        connectionSnapshot = connectionSnapshot,
        notificationStatus = notificationStatus,
        qrAvailability = qrAvailability,
        preferences = preferences,
        diagnostics = diagnostics,
        diagnosticEntries = diagnosticEntries,
        interruptedSession = interruptedSession,
        notificationPermissionPermanentlyDenied = notificationPermissionPermanentlyDenied,
    )

    ReticleNavHost(
        state = routeState,
        onUiInCaptureFlowChange = viewModel::setUiInCaptureFlow,
        onOpeningFinished = viewModel::markOpeningCompleted,
        onSsidChange = viewModel::updateSsid,
        onPasswordChange = viewModel::updatePassword,
        onClearManualPassword = viewModel::clearManualPassword,
        onConnectManual = viewModel::connectManual,
        onLaunchQrScanner = { onAccepted -> viewModel.scanQrCode(onAccepted) },
        onCancelConnecting = viewModel::cancelConnecting,
        onRetryLastConnection = viewModel::retryLastConnection,
        onDisconnectCamera = viewModel::disconnectCamera,
        onToggleRawConfirmed = viewModel::updateRawConfirmed,
        onSelectMode = viewModel::selectCaptureMode,
        onFramesCommitted = viewModel::updateTargetFramesInt,
        onIntervalTenthsCommitted = viewModel::updateIntervalTenths,
        onStartCapture = viewModel::startCaptureSession,
        onStopCapture = viewModel::stopCaptureSession,
        onResetFinished = viewModel::resetFinishedPresentation,
        onTriggerManualImmediateShot = viewModel::triggerImmediateShot,
        onAuthorizeReconnect = viewModel::authorizeReconnect,
        onAuthorizeTerminate = viewModel::authorizeTerminate,
        onSelectTheme = viewModel::setThemeMode,
        onSelectAccentMode = viewModel::setAccentMode,
        onApplyCustomAccent = viewModel::setCustomAccentArgb,
        onToggleMotion = viewModel::setMotionEnabled,
        onKeepDetails = viewModel::setKeepDetails,
        controls = controls,
        history = history,
        onControls = viewModel::requestControls,
        onToggleHaptics = viewModel::setHapticsEnabled,
        onToggleDebugSimulator = viewModel::toggleDebugSimulator,
        onRefreshDiagnostics = viewModel::refreshDiagnostics,
        onRefreshCameraBattery = viewModel::refreshCameraBatteryIfIdle,
        onRequestNotificationPermission = {
            viewModel.markNotificationPermissionPrompted()
            onRequestNotificationPermission()
        },
        onOpenAppSettings = onOpenAppSettings,
        modifier = modifier,
    )
}

@Composable
fun ReticleNavHost(
    state: ReticleRouteUiState,
    onUiInCaptureFlowChange: (Boolean) -> Unit,
    onOpeningFinished: () -> Unit,
    onSsidChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onClearManualPassword: () -> Unit,
    onConnectManual: () -> Boolean,
    onLaunchQrScanner: (onAccepted: () -> Unit) -> Unit,
    onCancelConnecting: () -> Unit,
    onRetryLastConnection: () -> Boolean,
    onDisconnectCamera: () -> Unit,
    onToggleRawConfirmed: (Boolean) -> Unit,
    onSelectMode: (CaptureMode, Boolean) -> Unit,
    onFramesCommitted: (Int) -> Unit,
    onIntervalTenthsCommitted: (Int) -> Unit,
    onStartCapture: () -> Unit,
    onStopCapture: () -> Unit,
    onResetFinished: () -> Unit,
    onTriggerManualImmediateShot: () -> Unit,
    onAuthorizeReconnect: () -> Unit,
    onAuthorizeTerminate: () -> Unit,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectAccentMode: (AccentMode) -> Unit,
    onApplyCustomAccent: (Int) -> Unit,
    onToggleMotion: (Boolean) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onToggleDebugSimulator: (Boolean) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onRefreshCameraBattery: () -> Unit = {},
    onKeepDetails: (Boolean) -> Unit = {},
    history: List<HistoryEntry> = emptyList(),
    controls: ShootingControls = ShootingControls(),
    onControls: (String?, String?) -> Unit = { _, _ -> },
    initialDestination: ReticleDestination? = null,
    nowProvider: (() -> Long)? = null,
) {
    val motionEnabled = LocalMotionEnabled.current
    val density = LocalDensity.current
    val slideOffsetPx = with(density) { 16.dp.roundToPx() }

    var backStack by remember {
        val start = initialDestination ?: if (state.interruptedSession != null) {
            ReticleDestination.RecoverySummary
        } else {
            ReticleDestination.Session
        }
        mutableStateOf(listOf(start))
    }
    var lastNavigationWasForward by remember { mutableStateOf(true) }

    // Local transient surfaces on Session (never persisted across process death)
    var cameraMenuOpen by remember { mutableStateOf(false) }
    val terminal = state.serviceState == ForegroundServiceState.STOPPED &&
        state.sessionSnapshot.isTerminal && state.sessionSnapshot.sessionId.isNotEmpty()
    var detailLevel by remember(terminal, state.preferences.keepDetailsExpanded) {
        mutableStateOf(if (terminal || state.preferences.keepDetailsExpanded) 1 else 0)
    }
    var replay by remember { mutableStateOf(false) }
    fun closeMenu() {
        cameraMenuOpen = false
        onClearManualPassword()
    }

    val currentDestination = backStack.last()

    fun push(dest: ReticleDestination) {
        if (backStack.lastOrNull() == dest) return
        lastNavigationWasForward = true
        backStack = backStack + dest
    }

    fun pop() {
        if (backStack.size <= 1) return
        lastNavigationWasForward = false
        backStack = backStack.dropLast(1)
    }

    fun replaceTop(dest: ReticleDestination, forward: Boolean = true) {
        lastNavigationWasForward = forward
        backStack = backStack.dropLast(1) + dest
    }

    fun popToSession() {
        lastNavigationWasForward = false
        backStack = listOf(ReticleDestination.Session)
    }

    // Track whether the user is within the Pairing/Session flow (Settings & overlays remain in-flow).
    LaunchedEffect(currentDestination) {
        val inFlow = currentDestination !is ReticleDestination.RecoverySummary &&
            currentDestination !is ReticleDestination.RecoveryChecks &&
            currentDestination !is ReticleDestination.RecoveryDiscard
        onUiInCaptureFlowChange(inFlow)
    }

    // Derived camera connectivity and readiness
    val simConnected = state.form.useDebugSimulator &&
        BuildConfig.ENABLE_DEBUG_SIMULATOR &&
        state.form.discoveryResult?.ok == true
    val isBound = simConnected || state.connectionSnapshot.state == ConnectionState.BOUND
    val isNetworkInterrupted = !simConnected && state.connectionSnapshot.state == ConnectionState.LOST
    val isCameraReady = isBound && state.form.discoveryResult?.ok == true && state.form.discoveryResult.readyForCapture

    // Close camera menu only when an active connection drops (bound -> unbound).
    var wasBound by remember { mutableStateOf(isBound) }
    LaunchedEffect(isBound) {
        if (wasBound && !isBound) {
            cameraMenuOpen = false
        }
        wasBound = isBound
    }

    // Refresh battery % every time the connected camera menu opens.
    LaunchedEffect(cameraMenuOpen, isBound) {
        if (cameraMenuOpen && isBound) {
            onRefreshCameraBattery()
        }
    }

    // Observe Connecting outcome ONLY while on Connecting screen (zero side effects elsewhere).
    LaunchedEffect(
        currentDestination,
        isBound,
        state.form.isDiscovering,
        state.form.discoveryResult,
        state.connectionSnapshot.state,
        state.connectionSnapshot.lastError,
    ) {
        if (currentDestination == ReticleDestination.Connecting) {
            val disc = state.form.discoveryResult
            when {
                isBound && !state.form.isDiscovering && disc?.ok == true -> {
                    popToSession()
                }
                !state.form.isDiscovering &&
                    state.connectionSnapshot.state == ConnectionState.DISCONNECTED &&
                    !state.connectionSnapshot.lastError.isNullOrBlank() -> {
                    replaceTop(ReticleDestination.ConnectionFailed, forward = true)
                }
                !state.form.isDiscovering && isBound && disc != null && !disc.ok -> {
                    replaceTop(ReticleDestination.ConnectionFailed, forward = true)
                }
            }
        }
    }

    // Opening overlay (`01 · Opening`): cold launch only; skipped on warm returns, active session, recovery, or reduced motion.
    val showOpening = replay || currentDestination == ReticleDestination.Session &&
        !state.form.hasCompletedOpening &&
        state.serviceState == ForegroundServiceState.STOPPED &&
        state.interruptedSession == null &&
        motionEnabled

    LaunchedEffect(showOpening, motionEnabled) {
        if (!motionEnabled && !state.form.hasCompletedOpening) {
            onOpeningFinished()
        }
    }

    // Predictive Back Gesture: interactive visual preview while swiping back; dismisses topmost surface on commit.
    val haptics = rememberReticleHaptics()
    var backGestureProgress by remember { mutableFloatStateOf(0f) }
    var backSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val canHandleBack = replay || cameraMenuOpen || (currentDestination == ReticleDestination.Session && detailLevel > 0) || backStack.size > 1

    PredictiveBackHandler(enabled = canHandleBack) { progressFlow ->
        try {
            progressFlow.collect { backEvent ->
                backGestureProgress = backEvent.progress
                backSwipeEdge = backEvent.swipeEdge
            }
            backGestureProgress = 0f
            haptics.button()
            when {
                replay -> replay = false
                cameraMenuOpen -> closeMenu()
                currentDestination == ReticleDestination.Session && detailLevel > 0 -> detailLevel--
                currentDestination == ReticleDestination.Connecting -> {
                    onCancelConnecting()
                    pop()
                }
                currentDestination == ReticleDestination.ManualWifi -> {
                    onClearManualPassword()
                    pop()
                }
                else -> pop()
            }
        } catch (_: CancellationException) {
            backGestureProgress = 0f
        }
    }

    val configuredFrames = state.form.targetFramesInput.trim().toIntOrNull()
        ?.coerceIn(WheelSpecs.MIN_FRAMES, WheelSpecs.MAX_FRAMES) ?: 120
    val configuredIntervalTenths = state.form.intervalSecondsInput.trim().toDoubleOrNull()
        ?.let { WheelSpecs.secondsToTenths(it) } ?: 50

    val cameraChipLabel = formatCameraChipLabel(
        modelName = state.form.discoveryResult?.modelName ?: state.form.discoveryResult?.applicationName,
        isSimulated = simConnected,
    )
    val cameraReadinessLabel = when {
        !isBound -> if (isNetworkInterrupted) "Reconnecting..." else "Offline"
        state.form.isDiscovering -> "Checking..."
        state.form.discoveryResult == null -> "Connected"
        state.form.discoveryResult.readyForCapture -> "Ready"
        else -> state.form.discoveryResult.cameraStatus ?: "Not ready"
    }

    val formatLabel = state.form.discoveryResult?.stillQuality?.takeIf { it.isNotBlank() }
        ?: if (state.form.rawConfirmedOnCamera) "RAW" else "—"

    val sessionUiState = SessionScreenUiState(
        isConnected = isBound,
        isNetworkInterrupted = isNetworkInterrupted,
        isCameraReady = isCameraReady,
        cameraChipLabel = cameraChipLabel,
        modelName = state.form.discoveryResult?.modelName.orEmpty(),
        wifiSsid = if (simConnected) "Loopback Sim" else state.connectionSnapshot.ssid.orEmpty(),
        cameraReadinessLabel = cameraReadinessLabel,
        batteryPercent = state.form.discoveryResult?.batteryPercent,
        batteryStatus = state.form.discoveryResult?.batteryStatus,
        formatLabel = formatLabel,
        rawConfirmed = state.form.rawConfirmedOnCamera,
        mode = state.form.mode,
        autoRefillImmediate = state.form.autoRefillImmediate,
        configuredFrames = configuredFrames,
        configuredIntervalTenths = configuredIntervalTenths,
        serviceState = state.serviceState,
        session = state.sessionSnapshot,
        settingsOpen = currentDestination == ReticleDestination.Settings ||
            currentDestination == ReticleDestination.History ||
            currentDestination == ReticleDestination.Appearance ||
            currentDestination == ReticleDestination.CustomAccent,
        cameraMenuOpen = cameraMenuOpen,
        detailsExpanded = detailLevel > 0,
        debugExpanded = detailLevel == 2,
        hideHeaderLogoForOpening = showOpening,
    )

    val predictiveScreenProgress = if (motionEnabled && !cameraMenuOpen && !replay && backStack.size > 1) {
        backGestureProgress
    } else {
        0f
    }
    val predictivePopupProgress = if (motionEnabled && cameraMenuOpen) backGestureProgress else 0f

    val routeFocus = remember { ControlFocus() }
    LaunchedEffect(currentDestination) {
        routeFocus.clearImmediate()
    }
    LaunchedEffect(cameraMenuOpen) {
        if (!cameraMenuOpen) {
            routeFocus.clearImmediate()
        }
    }

    CompositionLocalProvider(LocalControlFocus provides routeFocus) {
        Box(modifier = modifier.fillMaxSize().background(LocalReticleColors.current.background)) {
        AnimatedContent(
            targetState = currentDestination,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (predictiveScreenProgress > 0f) {
                        val direction = if (backSwipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                        Modifier
                            .graphicsLayer {
                                val s = 1f - 0.08f * predictiveScreenProgress
                                scaleX = s
                                scaleY = s
                                translationX = direction * 28.dp.toPx() * predictiveScreenProgress
                                alpha = 1f - 0.10f * predictiveScreenProgress
                            }
                            .clip(RoundedCornerShape((22f * predictiveScreenProgress).dp))
                    } else {
                        Modifier
                    },
                ),
            transitionSpec = {
                val dur = if (motionEnabled) 200 else 0
                when {
                    targetState == ReticleDestination.RecoveryDiscard -> {
                        (slideInVertically(tween(dur)) { it / 6 } + fadeIn(tween(dur))) togetherWith
                            fadeOut(tween(dur))
                    }
                    initialState == ReticleDestination.RecoveryDiscard -> {
                        fadeIn(tween(dur)) togetherWith
                            (slideOutVertically(tween(dur)) { it / 6 } + fadeOut(tween(dur)))
                    }
                    targetState == ReticleDestination.RecoveryChecks || initialState == ReticleDestination.RecoveryChecks -> {
                        fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
                    }
                    lastNavigationWasForward -> {
                        (slideInHorizontally(tween(dur)) { slideOffsetPx } + fadeIn(tween(dur))) togetherWith
                            fadeOut(tween(dur))
                    }
                    else -> {
                        (slideInHorizontally(tween(dur)) { -slideOffsetPx } + fadeIn(tween(dur))) togetherWith
                            (slideOutHorizontally(tween(dur)) { slideOffsetPx } + fadeOut(tween(dur)))
                    }
                }
            },
            label = "reticle navigation",
        ) { dest ->
            when (dest) {
                ReticleDestination.Session -> {
                    SessionScreen(
                        state = sessionUiState,
                        onOpenPairing = { cameraMenuOpen = true },
                        onToggleCameraMenu = { cameraMenuOpen = !cameraMenuOpen },
                        onDismissCameraMenu = ::closeMenu,
                        controlsBusy = controls.busy,
                        cameraControls = {
                            SettingLine("Shooting controls", "›", {
                                closeMenu()
                                push(ReticleDestination.Shooting)
                                onControls(null, null)
                            }, enabled = isCameraReady && !sessionUiState.isSessionActive && cameraMenuOpen && !controls.busy)
                        },
                        offlineMenu = {
                            OfflineMenu(
                                form = state.form,
                                onScan = {
                                    onLaunchQrScanner {
                                        closeMenu()
                                        push(ReticleDestination.Connecting)
                                    }
                                },
                                onSsid = onSsidChange,
                                onPassword = onPasswordChange,
                                clearPassword = onClearManualPassword,
                                onConnect = {
                                    if (onConnectManual()) {
                                        closeMenu()
                                        push(ReticleDestination.Connecting)
                                    }
                                },
                                onEnableSimulator = if (BuildConfig.ENABLE_DEBUG_SIMULATOR) {
                                    {
                                        closeMenu()
                                        onToggleDebugSimulator(true)
                                    }
                                } else {
                                    null
                                },
                            )
                        },
                        debugPanel = {
                            SectionCaption("Debug")
                            SettingLine("Engine", state.sessionSnapshot.engineState)
                            SettingLine("Diagnostics", "›", {
                                onRefreshDiagnostics()
                                push(ReticleDestination.Diagnostics)
                            })
                        },
                        onToggleRawConfirmed = onToggleRawConfirmed,
                        onDisconnectCamera = {
                            cameraMenuOpen = false
                            onDisconnectCamera()
                        },
                        onOpenSettings = {
                            cameraMenuOpen = false
                            push(ReticleDestination.Settings)
                        },
                        onToggleDetails = { expanded -> detailLevel = if (expanded) 1 else 0 },
                        onDetailLevel = { detailLevel = it },
                        onSelectMode = onSelectMode,
                        onFramesCommitted = onFramesCommitted,
                        onIntervalTenthsCommitted = onIntervalTenthsCommitted,
                        onStartCapture = onStartCapture,
                        onStopCapture = onStopCapture,
                        onResetFinished = onResetFinished,
                        onTriggerManualImmediateShot = onTriggerManualImmediateShot,
                        onAuthorizeReconnect = onAuthorizeReconnect,
                        onAuthorizeTerminate = onAuthorizeTerminate,
                        nowProvider = nowProvider,
                        predictivePopupDismissProgress = predictivePopupProgress,
                    )
                }

                ReticleDestination.PairCamera -> {
                    PairCameraScreen(
                        onBack = { pop() },
                        onSelectQr = {
                            if (state.qrAvailability == QrScannerAvailability.UNAVAILABLE) {
                                push(ReticleDestination.PermissionNeeded(PermissionPromptKind.QR_SCANNER_OFFLINE))
                            } else {
                                push(ReticleDestination.ScanQr)
                            }
                        },
                        onSelectManual = { push(ReticleDestination.ManualWifi) },
                    )
                }

                ReticleDestination.ScanQr -> {
                    val hint = when (state.qrAvailability) {
                        QrScannerAvailability.CHECKING -> "Checking Google Code Scanner…"
                        QrScannerAvailability.INSTALLING -> "Preparing Google Code Scanner while online…"
                        QrScannerAvailability.UNAVAILABLE -> "Scanner module unavailable offline. Use manual entry."
                        else -> "Tap frame to scan Sony QR code."
                    }
                    ScanQrScreen(
                        errorMessage = state.form.qrErrorMessage,
                        scannerStatusHint = hint,
                        onBack = { pop() },
                        onLaunchScanner = {
                            onLaunchQrScanner {
                                push(ReticleDestination.Connecting)
                            }
                        },
                        onEnterManually = { push(ReticleDestination.ManualWifi) },
                    )
                }

                ReticleDestination.ManualWifi -> {
                    ManualWifiScreen(
                        ssid = state.form.ssidInput,
                        password = state.form.passwordInput,
                        validationError = state.form.manualErrorMessage,
                        onSsidChange = onSsidChange,
                        onPasswordChange = onPasswordChange,
                        onConnect = {
                            if (onConnectManual()) {
                                push(ReticleDestination.Connecting)
                            }
                        },
                        onBack = {
                            onClearManualPassword()
                            pop()
                        },
                    )
                }

                is ReticleDestination.PermissionNeeded -> {
                    when (dest.kind) {
                        PermissionPromptKind.NOTIFICATIONS -> {
                            PermissionNeededScreen(
                                title = "Notification access",
                                explanation = "Allow notifications so Reticle can display live capture progress while locked.",
                                allowLabel = "Allow notifications",
                                permanentlyDenied = state.notificationPermissionPermanentlyDenied,
                                secondaryLabel = "Continue without",
                                onAllowOrSettings = {
                                    if (state.notificationPermissionPermanentlyDenied) {
                                        onOpenAppSettings()
                                    } else {
                                        onRequestNotificationPermission()
                                    }
                                },
                                onSecondary = { pop() },
                                onBack = { pop() },
                            )
                        }

                        PermissionPromptKind.QR_SCANNER_OFFLINE -> {
                            PermissionNeededScreen(
                                title = "QR scanner unavailable",
                                explanation = "Google Code Scanner needs a one-time module install while online, or you can enter camera Wi-Fi details manually.",
                                allowLabel = "Try scanner anyway",
                                permanentlyDenied = false,
                                secondaryLabel = "Enter manually",
                                onAllowOrSettings = { replaceTop(ReticleDestination.ScanQr) },
                                onSecondary = { replaceTop(ReticleDestination.ManualWifi) },
                                onBack = { pop() },
                            )
                        }
                    }
                }

                ReticleDestination.Connecting -> {
                    val subtitle = when {
                        state.connectionSnapshot.awaitingUserApproval ->
                            "Approve camera Wi-Fi on Android to continue."
                        state.form.isDiscovering ->
                            "Verifying your α7 II on camera Wi-Fi."
                        else ->
                            "Looking for your α7 II on camera Wi-Fi."
                    }
                    ConnectingScreen(
                        subtitle = subtitle,
                        onCancel = {
                            onCancelConnecting()
                            pop()
                        },
                        onBack = {
                            onCancelConnecting()
                            pop()
                        },
                    )
                }

                ReticleDestination.ConnectionFailed -> {
                    val cause = state.form.discoveryResult?.error
                        ?: state.connectionSnapshot.lastError
                        ?: "Check camera Wi-Fi and Smart Remote, then retry."
                    ConnectionFailedScreen(
                        cause = cause,
                        canRetry = state.form.canRetryLastPairing,
                        onRetry = {
                            if (onRetryLastConnection()) {
                                replaceTop(ReticleDestination.Connecting, forward = false)
                            }
                        },
                        onPairCamera = {
                            lastNavigationWasForward = false
                            backStack = listOf(ReticleDestination.Session)
                            cameraMenuOpen = true
                        },
                        onBack = { popToSession() },
                    )
                }

                // Phase 3B recovery screens: consume read-only journal projections only.
                ReticleDestination.RecoverySummary -> {
                    val proj = state.interruptedSession
                    if (proj != null) {
                        InterruptedSessionScreen(
                            projection = proj,
                            onReviewSession = { push(ReticleDestination.RecoveryChecks) },
                            onDiscardSession = { push(ReticleDestination.RecoveryDiscard) },
                            onBack = { popToSession() },
                        )
                    } else {
                        LaunchedEffect(Unit) { popToSession() }
                    }
                }

                ReticleDestination.RecoveryChecks -> {
                    val proj = state.interruptedSession
                    if (proj != null) {
                        val sameCamera = isBound &&
                            state.form.discoveryResult?.ok == true &&
                            (proj.expectedUdn == null || state.form.discoveryResult.udn == proj.expectedUdn)
                        val checks = ResumeChecksProjection(
                            sameCameraVerified = sameCamera,
                            cameraReady = isCameraReady,
                            rawConfirmed = state.form.rawConfirmedOnCamera,
                            cameraMenuLabel = cameraChipLabel,
                        )
                        ResumeChecksScreen(
                            projection = proj,
                            checks = checks,
                            onOpenCameraMenu = {
                                if (isBound) {
                                    popToSession()
                                    cameraMenuOpen = true
                                } else {
                                    push(ReticleDestination.PairCamera)
                                }
                            },
                            onContinueRemaining = {
                                // Phase 3B durable continuation hook intentionally unimplemented until Phase 3B lands.
                            },
                            onBack = { pop() },
                        )
                    } else {
                        LaunchedEffect(Unit) { popToSession() }
                    }
                }

                ReticleDestination.RecoveryDiscard -> {
                    val proj = state.interruptedSession
                    if (proj != null) {
                        DiscardConfirmationScreen(
                            projection = proj,
                            onConfirmDiscard = {
                                // Phase 3B journal discard hook intentionally unimplemented until Phase 3B lands.
                                popToSession()
                            },
                            onCancel = { pop() },
                        )
                    } else {
                        LaunchedEffect(Unit) { popToSession() }
                    }
                }

                ReticleDestination.Shooting -> ShootingScreen(
                    controls, isCameraReady && !sessionUiState.isSessionActive, onControls, ::pop, sessionUiState.modelName,
                )
                ReticleDestination.History -> HistoryScreen(history) { pop() }
                ReticleDestination.Settings -> {
                    SettingsScreen(
                        preferences = state.preferences,
                        onHistory = { push(ReticleDestination.History) },
                        onOpenAppearance = { push(ReticleDestination.Appearance) },
                        onSelectTheme = onSelectTheme,
                        onToggleMotion = onToggleMotion,
                        onToggleHaptics = onToggleHaptics,
                        onBack = { pop() },
                        autoQueue = state.form.autoRefillImmediate,
                        sessionActive = state.serviceState != ForegroundServiceState.STOPPED,
                        useDebugSimulator = state.form.useDebugSimulator,
                        onToggleDebugSimulator = onToggleDebugSimulator,
                        onQueue = { onSelectMode(state.form.mode, it) },
                        onKeep = onKeepDetails,
                        onAccent = onSelectAccentMode,
                        onCustom = { push(ReticleDestination.CustomAccent) },
                        onReplay = { popToSession(); replay = true },
                        onDiagnostics = { onRefreshDiagnostics(); push(ReticleDestination.Diagnostics) },
                    )
                }
                ReticleDestination.Diagnostics -> DiagnosticsScreen(
                    state, cameraReadinessLabel, { pop() }, onRefreshDiagnostics, onToggleDebugSimulator,
                    requestPermission = { push(ReticleDestination.PermissionNeeded(PermissionPromptKind.NOTIFICATIONS)) },
                )

                ReticleDestination.Appearance -> {
                    AppearanceScreen(
                        preferences = state.preferences,
                        onSelectTheme = onSelectTheme,
                        onSelectAccentMode = onSelectAccentMode,
                        onOpenCustomAccent = { push(ReticleDestination.CustomAccent) },
                        onBack = { pop() },
                    )
                }

                ReticleDestination.CustomAccent -> {
                    CustomAccentScreen(
                        initialColorArgb = state.preferences.customAccentArgb,
                        onApply = { argb ->
                            onApplyCustomAccent(argb)
                            pop()
                        },
                        onCancel = { pop() },
                    )
                }
            }
        }

        // Cold-launch opening animation overlay (`01 · Opening`)
        if (showOpening) {
            OpeningOverlay(
                onFinished = { replay = false; onOpeningFinished() },
            )
        }

        FocusOutline(routeFocus)
    }
    }
}

fun formatCameraChipLabel(modelName: String?, isSimulated: Boolean): String {
    if (isSimulated) return "α7 II"
    val raw = modelName?.trim().orEmpty()
    return when {
        raw.isEmpty() -> "α7 II"
        raw.contains("ILCE-7M2", ignoreCase = true) -> "α7 II"
        raw.contains("SonyImagingDevice", ignoreCase = true) -> "α7 II"
        raw.length <= 12 -> raw
        else -> raw.take(11) + "…"
    }
}
