package com.reticle.app.ui

import android.app.Application
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.reticle.app.BuildConfig
import com.reticle.app.ReticleApplication
import com.reticle.app.bridge.BridgeNetworkHooks
import com.reticle.app.bridge.ShootingControls
import com.reticle.app.diagnostics.DiagnosticEntry
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionSnapshot
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.InterruptedSessionProjection
import com.reticle.app.model.NotificationDeliveryStatus
import com.reticle.app.model.PairingCredentials
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.ThemeMode
import com.reticle.app.model.UserInterventionDecision
import com.reticle.app.pairing.PayloadDecodeResult
import com.reticle.app.pairing.QrScannerAvailability
import com.reticle.app.pairing.SonyPayloadDecoder
import com.reticle.app.service.CaptureForegroundService
import com.reticle.app.ui.components.WheelSpecs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class PrototypeFormState(
    val ssidInput: String = "",
    val passwordInput: String = "",
    val pairingBanner: String? = null,
    val fallbackToManualNotice: String? = null,
    val qrErrorMessage: String? = null,
    val manualErrorMessage: String? = null,
    val isDiscovering: Boolean = false,
    val discoveryResult: CameraDiscoveryResult? = null,
    val lastVerifiedCameraId: String? = null,
    val canRetryLastPairing: Boolean = false,
    val mode: CaptureMode = CaptureMode.INTERVAL,
    val targetFramesInput: String = "120",
    val intervalSecondsInput: String = "5.0",
    val rawConfirmedOnCamera: Boolean = false,
    val requireRaw: Boolean = true,
    val autoRefillImmediate: Boolean = true,
    val useDebugSimulator: Boolean = false,
    val debugSimEndpoint: String? = null,
    val showDiagnostics: Boolean = false,
    val pendingUiReconnectFlow: Boolean = false,
    val hasCompletedOpening: Boolean = false,
    val notificationPermissionPrompted: Boolean = false,
)

/**
 * Lifecycle-aware ViewModel projecting state from Reticle's subsystems.
 *
 * Strictly obeys Phase 3A & 3C ownership contracts:
 * - Never executes camera RPCs on the UI thread or owns the engine worker.
 * - Never independently mutates capture engine states.
 * - Invalidates RAW confirmation on disconnect, camera identity change, or recovery.
 * - Ignores stale/late camera discovery callbacks via monotonic generation tracking.
 * - Never logs Wi-Fi passwords or persists credentials in saved UI state.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ReticleApplication
    private val connectionManager = app.connectionManager
    private val pythonBridge = app.pythonBridge
    val history = app.history.entries
    private val coordinator = app.sessionCoordinator
    private val notificationController = app.notificationController
    private val qrScanner = app.qrScannerCoordinator
    private val diagnosticLog = app.diagnosticLog
    private val preferencesRepository = app.preferencesRepository

    val serviceState: StateFlow<ForegroundServiceState> = coordinator.serviceState
    val sessionSnapshot: StateFlow<SessionSnapshot> = coordinator.sessionSnapshot
    val connectionSnapshot: StateFlow<ConnectionSnapshot> = connectionManager.snapshot
    val notificationStatus: StateFlow<NotificationDeliveryStatus> = notificationController.deliveryStatus
    val qrAvailability: StateFlow<QrScannerAvailability> = qrScanner.availability
    val diagnosticEntries: StateFlow<List<DiagnosticEntry>> = diagnosticLog.entries
    val preferences: StateFlow<AppearancePreferences> = preferencesRepository.preferences

    // Phase 3B durable journal is not yet integrated in this checkout; keep read-only projection null.
    private val _interruptedSession = MutableStateFlow<InterruptedSessionProjection?>(null)
    val interruptedSession: StateFlow<InterruptedSessionProjection?> = _interruptedSession.asStateFlow()

    private val _diagnostics = MutableStateFlow(RuntimeDiagnostics())
    val diagnostics: StateFlow<RuntimeDiagnostics> = _diagnostics.asStateFlow()

    private val _form = MutableStateFlow(PrototypeFormState(autoRefillImmediate = preferences.value.autoQueue))
    val form: StateFlow<PrototypeFormState> = _form.asStateFlow()

    // In-memory only for connection-only Retry on 07; never persisted or logged.
    @Volatile
    private var lastAttemptedCredentials: PairingCredentials? = null

    private val discoveryGeneration = AtomicLong(0L)

    init {
        initializeRuntimeAsync()
        checkQrModuleWhileOnline()
        observeConnectionForDiscovery()
        observeSessionForRawInvalidation()
    }

    private fun initializeRuntimeAsync() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val diag = pythonBridge.initializeRuntime()
                _diagnostics.value = diag
            } catch (t: Throwable) {
                diagnosticLog.error(TAG, "Python runtime init failed: ${t.message}")
            }
        }
    }

    private fun checkQrModuleWhileOnline() {
        viewModelScope.launch(Dispatchers.IO) {
            // Prepare Google Code Scanner module before joining the camera's offline Wi-Fi.
            if (connectionManager.snapshot.value.state == ConnectionState.DISCONNECTED) {
                qrScanner.ensureModuleAvailable(requestInstallIfMissing = true)
            }
        }
    }

    private fun observeConnectionForDiscovery() {
        var lastDiscoveredGen = -1L
        viewModelScope.launch {
            connectionManager.snapshot.collect { conn ->
                when (conn.state) {
                    ConnectionState.BOUND -> {
                        if (conn.generation != lastDiscoveredGen) {
                            lastDiscoveredGen = conn.generation
                            if (coordinator.serviceState.value == ForegroundServiceState.STOPPED) {
                                discoverAndVerifyCamera()
                            } else if (_form.value.pendingUiReconnectFlow) {
                                _form.update { it.copy(pendingUiReconnectFlow = false) }
                                coordinator.submitUserDecision(
                                    coordinator.activeSessionId(),
                                    UserInterventionDecision.RECONNECT,
                                )
                            }
                        }
                    }

                    ConnectionState.DISCONNECTED -> {
                        // Invalidate in-flight discovery and clear previous camera confirmation on disconnect.
                        discoveryGeneration.incrementAndGet()
                        val usingSim = _form.value.useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR
                        if (!usingSim) {
                            _form.update { current ->
                                current.copy(
                                    isDiscovering = false,
                                    discoveryResult = null,
                                    rawConfirmedOnCamera = false,
                                    pairingBanner = if (current.pairingBanner?.startsWith("Waiting for Android Wi-Fi approval") == true) {
                                        null
                                    } else {
                                        current.pairingBanner
                                    },
                                )
                            }
                        }
                    }

                    ConnectionState.LOST -> {
                        // Invalidate RAW confirmation on Wi-Fi interruption.
                        val usingSim = _form.value.useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR
                        if (!usingSim) {
                            _form.update { current ->
                                current.copy(
                                    rawConfirmedOnCamera = false,
                                    pairingBanner = if (current.pairingBanner?.startsWith("Waiting for Android Wi-Fi approval") == true) {
                                        null
                                    } else {
                                        current.pairingBanner
                                    },
                                )
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }
    }

    private fun observeSessionForRawInvalidation() {
        var lastSessionId = ""
        var lastRecoveryEpisodes = 0
        viewModelScope.launch {
            coordinator.sessionSnapshot.collect { snap ->
                if (snap.sessionId != lastSessionId) {
                    lastSessionId = snap.sessionId
                    lastRecoveryEpisodes = snap.recoveryEpisodes
                } else if (snap.recoveryEpisodes > lastRecoveryEpisodes || snap.isRecovering) {
                    lastRecoveryEpisodes = snap.recoveryEpisodes
                    if (_form.value.rawConfirmedOnCamera) {
                        diagnosticLog.info(TAG, "Invalidated RAW confirmation following recovery episode")
                        _form.update { it.copy(rawConfirmedOnCamera = false) }
                    }
                }
            }
        }
    }

    fun refreshDiagnostics() {
        notificationController.refreshCapabilities()
        _diagnostics.value = pythonBridge.currentDiagnostics()
    }

    /**
     * Fetches fresh camera battery % (and stillQuality) when the user opens the α7 II menu while idle.
     * Strictly idle-only, single non-polling RPC, and discards stale responses on disconnect/reconnect.
     */
    fun refreshCameraBatteryIfIdle() {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        val camera = _form.value.discoveryResult ?: return
        if (!camera.ok || _form.value.isDiscovering || camera.endpoint.isNullOrBlank()) return
        val simulated = camera.isSimulated && BuildConfig.ENABLE_DEBUG_SIMULATOR
        if (!simulated && !connectionManager.isBound()) return

        val expectedDiscGen = discoveryGeneration.get()
        val expectedConnGen = connectionManager.snapshot.value.generation
        val localIp = connectionManager.currentLocalIpv4()

        viewModelScope.launch(Dispatchers.IO) {
            val status = pythonBridge.refreshCameraStatus(camera, localIp) ?: return@launch
            val liveConn = connectionManager.snapshot.value
            val stillValid = expectedDiscGen == discoveryGeneration.get() &&
                coordinator.serviceState.value == ForegroundServiceState.STOPPED &&
                (simulated || (liveConn.state == ConnectionState.BOUND && liveConn.generation == expectedConnGen))
            if (!stillValid) return@launch

            _form.update { current ->
                val disc = current.discoveryResult ?: return@update current
                if (disc.endpoint != camera.endpoint) return@update current
                current.copy(
                    discoveryResult = disc.copy(
                        batteryPercent = status.batteryPercent ?: disc.batteryPercent,
                        batteryStatus = status.batteryStatus ?: disc.batteryStatus,
                        stillQuality = status.stillQuality ?: disc.stillQuality,
                    ),
                )
            }
        }
    }

    // ---- Preferences (theme, accent, motion, haptics only)

    fun setThemeMode(mode: ThemeMode) = preferencesRepository.setThemeMode(mode)
    fun setAccentMode(mode: AccentMode) = preferencesRepository.setAccentMode(mode)
    fun setCustomAccentArgb(argb: Int) = preferencesRepository.setCustomAccentArgb(argb)
    fun setMotionEnabled(enabled: Boolean) = preferencesRepository.setMotionEnabled(enabled)
    fun setKeepDetails(enabled: Boolean) = preferencesRepository.setKeepDetails(enabled)
    fun setHapticsEnabled(enabled: Boolean) = preferencesRepository.setHapticsEnabled(enabled)

    // ---- Form actions (preserved + Phase 3C wheel/mode helpers)

    fun updateSsid(value: String) = _form.update { it.copy(ssidInput = value, manualErrorMessage = null) }
    fun updatePassword(value: String) = _form.update { it.copy(passwordInput = value, manualErrorMessage = null) }
    fun clearManualPassword() = _form.update { it.copy(passwordInput = "") }
    fun clearQrError() = _form.update { it.copy(qrErrorMessage = null) }
    fun clearManualError() = _form.update { it.copy(manualErrorMessage = null) }
    fun markOpeningCompleted() = _form.update { it.copy(hasCompletedOpening = true) }
    fun markNotificationPermissionPrompted() = _form.update { it.copy(notificationPermissionPrompted = true) }

    fun updateMode(mode: CaptureMode) = _form.update { it.copy(mode = mode) }

    fun selectCaptureMode(mode: CaptureMode, autoRefillImmediate: Boolean) {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        preferencesRepository.setAutoQueue(autoRefillImmediate)
        _form.update {
            it.copy(
                mode = mode,
                autoRefillImmediate = autoRefillImmediate,
                // Preserve last valid intervalSecondsInput across mode switches.
            )
        }
    }

    fun updateTargetFrames(value: String) = _form.update { it.copy(targetFramesInput = value) }

    fun updateTargetFramesInt(frames: Int) {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        val clamped = frames.coerceIn(WheelSpecs.MIN_FRAMES, WheelSpecs.MAX_FRAMES)
        _form.update { it.copy(targetFramesInput = clamped.toString()) }
    }

    fun updateIntervalSeconds(value: String) = _form.update { it.copy(intervalSecondsInput = value) }

    fun updateIntervalTenths(tenths: Int) {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        val clamped = tenths.coerceIn(WheelSpecs.MIN_INTERVAL_TENTHS, WheelSpecs.MAX_INTERVAL_TENTHS)
        val formatted = String.format(Locale.US, "%.1f", clamped / 10.0)
        _form.update { it.copy(intervalSecondsInput = formatted) }
    }

    fun updateRawConfirmed(confirmed: Boolean) {
        // Lock RAW confirmation during active capture.
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        _form.update { it.copy(rawConfirmedOnCamera = confirmed) }
    }

    fun updateRequireRaw(requireRaw: Boolean) = _form.update { it.copy(requireRaw = requireRaw) }
    fun updateAutoRefillImmediate(autoRefill: Boolean) = _form.update { it.copy(autoRefillImmediate = autoRefill) }
    fun toggleDiagnostics() = _form.update { it.copy(showDiagnostics = !it.showDiagnostics) }

    fun toggleDebugSimulator(enabled: Boolean) {
        if (!BuildConfig.ENABLE_DEBUG_SIMULATOR) return
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        discoveryGeneration.incrementAndGet()
        _form.update {
            it.copy(
                useDebugSimulator = enabled,
                discoveryResult = null,
                rawConfirmedOnCamera = false,
                pairingBanner = if (enabled) "DEBUG SIMULATOR enabled (loopback test double, NOT physical hardware)" else null,
            )
        }
        if (enabled) {
            viewModelScope.launch(Dispatchers.IO) {
                val ep = pythonBridge.startDebugSimulator(exposureDelaySeconds = 0.25, longExposure40403Count = 0)
                _form.update { it.copy(debugSimEndpoint = ep) }
                if (ep != null) {
                    discoverAndVerifyCamera(endpointOverride = ep, simulated = true)
                }
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                pythonBridge.stopDebugSimulator()
                _form.update { it.copy(debugSimEndpoint = null, discoveryResult = null, rawConfirmedOnCamera = false) }
            }
        }
    }

    // ---- Pairing workflow (Diagram 09 + Phase 3C screens 02-07)

    fun connectManual(): Boolean {
        val current = _form.value
        return when (val result = SonyPayloadDecoder.validateManual(current.ssidInput, current.passwordInput)) {
            is PayloadDecodeResult.Supported -> {
                _form.update { it.copy(manualErrorMessage = null, passwordInput = "") }
                beginPairing(result.credentials)
                true
            }

            is PayloadDecodeResult.Unsupported -> {
                _form.update {
                    it.copy(
                        fallbackToManualNotice = result.reason,
                        manualErrorMessage = result.reason,
                    )
                }
                false
            }
        }
    }

    fun scanQrCode(onAccepted: (() -> Unit)? = null) {
        viewModelScope.launch {
            _form.update {
                it.copy(
                    pairingBanner = "Launching Google Code Scanner…",
                    fallbackToManualNotice = null,
                    qrErrorMessage = null,
                )
            }
            when (val decoded = qrScanner.scanAndDecode()) {
                is PayloadDecodeResult.Supported -> {
                    _form.update {
                        it.copy(
                            ssidInput = decoded.credentials.ssid,
                            passwordInput = "",
                            qrErrorMessage = null,
                            pairingBanner = "QR decoded for '${decoded.credentials.ssid}'",
                        )
                    }
                    beginPairing(decoded.credentials)
                    onAccepted?.invoke()
                }

                is PayloadDecodeResult.Unsupported -> {
                    _form.update {
                        it.copy(
                            pairingBanner = null,
                            fallbackToManualNotice = decoded.reason,
                            qrErrorMessage = decoded.reason,
                        )
                    }
                }
            }
        }
    }

    fun onNfcDecoded(result: PayloadDecodeResult) {
        when (result) {
            is PayloadDecodeResult.Supported -> {
                _form.update {
                    it.copy(
                        ssidInput = result.credentials.ssid,
                        passwordInput = "",
                        fallbackToManualNotice = null,
                        pairingBanner = "NFC decoded for '${result.credentials.ssid}'",
                    )
                }
                beginPairing(result.credentials)
            }

            is PayloadDecodeResult.Unsupported -> {
                _form.update {
                    it.copy(
                        pairingBanner = null,
                        fallbackToManualNotice = result.reason,
                    )
                }
            }
        }
    }

    private fun beginPairing(credentials: PairingCredentials) {
        lastAttemptedCredentials = credentials
        discoveryGeneration.incrementAndGet()
        _form.update {
            it.copy(
                fallbackToManualNotice = null,
                manualErrorMessage = null,
                qrErrorMessage = null,
                discoveryResult = null,
                rawConfirmedOnCamera = false,
                canRetryLastPairing = true,
                pairingBanner = "Waiting for Android Wi-Fi approval for '${credentials.ssid}'…",
            )
        }
        connectionManager.connectForPairing(credentials)
    }

    /**
     * Retries only the camera Wi-Fi connection using the last validated credentials
     * (`07 · Connection failed`). Never triggers a capture session.
     */
    fun retryLastConnection(): Boolean {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return false
        val creds = lastAttemptedCredentials ?: return false
        beginPairing(creds)
        return true
    }

    /**
     * Cancels pending connection and/or camera discovery (`06 · Connecting`),
     * bumping generation so any late callbacks from the cancelled attempt are ignored.
     */
    fun cancelConnecting() {
        discoveryGeneration.incrementAndGet()
        if (coordinator.serviceState.value == ForegroundServiceState.STOPPED) {
            connectionManager.release("Connection cancelled by user", clearCredentials = false)
        }
        _form.update {
            it.copy(
                isDiscovering = false,
                discoveryResult = null,
                rawConfirmedOnCamera = false,
                pairingBanner = null,
            )
        }
    }

    fun abandonPairing() {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        discoveryGeneration.incrementAndGet()
        lastAttemptedCredentials = null
        connectionManager.release("Pairing abandoned by user", clearCredentials = true)
        _form.update {
            it.copy(
                discoveryResult = null,
                rawConfirmedOnCamera = false,
                passwordInput = "",
                canRetryLastPairing = false,
                isDiscovering = false,
                pairingBanner = "Pairing released",
            )
        }
    }

    fun disconnectCamera() {
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) return
        if (_form.value.useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR) {
            toggleDebugSimulator(false)
            return
        }
        abandonPairing()
    }

    fun discoverAndVerifyCamera(
        endpointOverride: String? = null,
        simulated: Boolean = _form.value.useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR,
    ) {
        val attemptGen = discoveryGeneration.incrementAndGet()
        val expectedConnGen = connectionManager.snapshot.value.generation
        viewModelScope.launch(Dispatchers.IO) {
            _form.update { it.copy(isDiscovering = true) }
            val hooks = object : BridgeNetworkHooks {
                override fun isNetworkBound(): Boolean = simulated || connectionManager.isBound()
                override fun getLocalIpv4(): String? = connectionManager.currentLocalIpv4()
                override fun acquireMulticastLock(): Boolean =
                    if (simulated) true else connectionManager.acquireMulticastLock()

                override fun releaseMulticastLock() {
                    if (!simulated) connectionManager.releaseMulticastLock()
                }

                override fun requestCameraNetworkForRecovery(timeoutSeconds: Double): Boolean = false
            }
            val result = try {
                pythonBridge.discoverAndVerify(
                    localIpv4 = connectionManager.currentLocalIpv4(),
                    endpointOverride = endpointOverride ?: _form.value.debugSimEndpoint,
                    isSimulated = simulated,
                    networkHooks = hooks,
                )
            } catch (t: Throwable) {
                CameraDiscoveryResult(ok = false, error = t.message ?: "Discovery error")
            }

            // Ignore late/stale callbacks from a cancelled or superseded connection attempt.
            val currentConn = connectionManager.snapshot.value
            val isStale = attemptGen != discoveryGeneration.get() ||
                (!simulated && (currentConn.generation != expectedConnGen || currentConn.state != ConnectionState.BOUND))
            if (isStale) {
                diagnosticLog.info(TAG, "Ignored stale camera discovery result (attemptGen=$attemptGen)")
                return@launch
            }

            if (result.ok) {
                diagnosticLog.info(
                    TAG,
                    "Camera verified: model=${result.modelName ?: result.applicationName}, " +
                        "udn=${result.udn ?: "none"}, ep=${result.endpoint}, " +
                        "status=${result.cameraStatus}, ready=${result.readyForCapture}, " +
                        "storage=${result.storageStatus ?: "unknown"}, raw=${result.rawValidationStatus ?: "-"}, " +
                        "rttMs=${result.snapshotLatencyMs ?: -1.0}, sim=${result.isSimulated}",
                )
            } else {
                diagnosticLog.warn(TAG, "Camera verification failed: ${result.error}")
            }

            val resolvedId = result.udn ?: result.endpoint
            _form.update { current ->
                val cameraChanged = resolvedId != null &&
                    current.lastVerifiedCameraId != null &&
                    current.lastVerifiedCameraId != resolvedId
                current.copy(
                    isDiscovering = false,
                    discoveryResult = result,
                    lastVerifiedCameraId = if (result.ok && resolvedId != null) resolvedId else current.lastVerifiedCameraId,
                    rawConfirmedOnCamera = if (!result.ok || cameraChanged) false else current.rawConfirmedOnCamera,
                    pairingBanner = if (result.ok) {
                        "Verified ${result.modelName ?: result.applicationName ?: "Sony camera"} (${result.cameraStatus})"
                    } else {
                        result.error
                    },
                )
            }
            _diagnostics.value = pythonBridge.currentDiagnostics()
        }
    }

    // ---- Session commands (delegated to Foreground Service)

    private val _controls = MutableStateFlow(ShootingControls())
    val controls = _controls.asStateFlow()

    // Initiated only by the user's Load, Refresh or Apply gesture. The Python bridge
    // calls the guard before every RPC, including the final setting change.
    fun requestControls(key: String?, selection: String?) {
        val camera = form.value.discoveryResult ?: return
        val connection = connectionSnapshot.value
        val epoch = discoveryGeneration.get()
        val current = java.util.concurrent.Callable {
            val live = connectionSnapshot.value
            serviceState.value == ForegroundServiceState.STOPPED && epoch == discoveryGeneration.get() &&
                form.value.discoveryResult == camera && !form.value.isDiscovering &&
                (if (camera.isSimulated) BuildConfig.ENABLE_DEBUG_SIMULATOR && form.value.useDebugSimulator
                else live.state == ConnectionState.BOUND && connection.generation == live.generation &&
                    live.localIpv4 != null && live.localIpv4 == connection.localIpv4)
        }
        if (_controls.value.busy || !camera.ok || !camera.readyForCapture ||
            camera.endpoint.isNullOrBlank() || !current.call()) return
        if (key != null && _controls.value.rows.none { it.key == key && selection in it.options }) return
        _controls.value = ShootingControls(busy = true)
        viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                pythonBridge.cameraControls(camera, connection.localIpv4, key, selection, current)
            } catch (_: Exception) {
                ShootingControls(error = "Camera did not respond. Refresh to check the current values.")
            }
            if (current.call()) {
                _controls.value = result
                val updatedQuality = result.stillQuality
                if (!updatedQuality.isNullOrBlank()) {
                    _form.update { f ->
                        f.copy(discoveryResult = f.discoveryResult?.copy(stillQuality = updatedQuality))
                    }
                }
            } else {
                _controls.value = ShootingControls()
            }
        }
    }

    fun startCaptureSession() {
        if (_controls.value.busy) return
        // Revalidate single active session at owner (double-tap protection).
        if (coordinator.serviceState.value != ForegroundServiceState.STOPPED) {
            diagnosticLog.info(TAG, "Ignored duplicate Start while service is ${coordinator.serviceState.value}")
            return
        }
        val current = _form.value
        val count = current.targetFramesInput.trim().toIntOrNull()
        val interval = current.intervalSecondsInput.trim().toDoubleOrNull()
        if (count == null || count !in 1..SessionConfig.MAX_SESSION_FRAMES) {
            _form.update {
                it.copy(pairingBanner = "Logical frame count must be between 1 and ${SessionConfig.MAX_SESSION_FRAMES}")
            }
            return
        }
        if (current.mode == CaptureMode.INTERVAL && (interval == null || interval <= 0.0)) {
            _form.update { it.copy(pairingBanner = "Interval must be > 0 seconds") }
            return
        }
        val simulated = current.useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR
        if (!simulated && !connectionManager.isBound()) {
            _form.update { it.copy(pairingBanner = "Pair and bind to camera Wi-Fi before starting capture") }
            return
        }
        // Revalidate RAW confirmation gate before dispatching foreground service start.
        if (current.requireRaw && !current.rawConfirmedOnCamera) {
            _form.update { it.copy(pairingBanner = "Confirm RAW is configured on the camera before starting") }
            return
        }

        val config = SessionConfig(
            mode = current.mode,
            targetFrames = count,
            intervalSeconds = if (current.mode == CaptureMode.INTERVAL) interval else null,
            requireRaw = current.requireRaw,
            enforceRaw = true,
            rawConfirmedOnCamera = current.rawConfirmedOnCamera,
            autoRefillImmediate = current.autoRefillImmediate,
            endpointOverride = if (simulated) current.debugSimEndpoint else current.discoveryResult?.endpoint,
            useDebugSimulator = simulated,
        )

        val intent = CaptureForegroundService.createStartIntent(app, config)
        ContextCompat.startForegroundService(app, intent)
    }

    fun stopCaptureSession() {
        coordinator.stopSession(coordinator.activeSessionId(), "Stopped from UI")
    }

    fun resetFinishedPresentation() {
        coordinator.resetFinishedPresentation()
    }

    fun triggerImmediateShot() {
        coordinator.submitImmediate(coordinator.activeSessionId())
    }

    fun authorizeReconnect() {
        val snap = sessionSnapshot.value
        if (!snap.isAwaitingUser) return
        val activeId = coordinator.activeSessionId() ?: snap.sessionId

        if (!snap.isSimulated && !connectionManager.isBound() && connectionManager.hasStoredCredentials()) {
            // Legitimate user-visible Android Wi-Fi consent flow before resuming engine recovery.
            _form.update { it.copy(pendingUiReconnectFlow = true) }
            val started = connectionManager.reconnectFromUserAction()
            if (!started) {
                _form.update { it.copy(pendingUiReconnectFlow = false) }
                coordinator.submitUserDecision(activeId, UserInterventionDecision.RECONNECT)
            }
        } else {
            coordinator.submitUserDecision(activeId, UserInterventionDecision.RECONNECT)
        }
    }

    fun authorizeTerminate() {
        val activeId = coordinator.activeSessionId() ?: sessionSnapshot.value.sessionId
        _form.update { it.copy(pendingUiReconnectFlow = false) }
        coordinator.submitUserDecision(activeId, UserInterventionDecision.TERMINATE)
    }

    fun onNotificationReconnectIntent(sessionId: String?) {
        if (sessionId == null || sessionId == coordinator.activeSessionId()) {
            authorizeReconnect()
        }
    }

    // ---- Wi-Fi idle flow tracking

    fun setUiInCaptureFlow(inFlow: Boolean) {
        coordinator.setUiInCaptureFlow(inFlow)
    }

    /**
     * Releases an idle Wi-Fi lease only when the Activity is actually finishing
     * (never on rotation / configuration change and never while a session is active).
     */
    fun onActivityDestroyed(isChangingConfigurations: Boolean) {
        if (!isChangingConfigurations) {
            coordinator.releaseIdleLeaseIfPossible("Activity closed while idle")
        }
    }

    companion object {
        private const val TAG = "MainViewModel"
    }
}
