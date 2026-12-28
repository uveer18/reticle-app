package com.reticle.app.ui

import android.app.Application
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.reticle.app.BuildConfig
import com.reticle.app.ReticleApplication
import com.reticle.app.bridge.BridgeNetworkHooks
import com.reticle.app.diagnostics.DiagnosticEntry
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionSnapshot
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.NotificationDeliveryStatus
import com.reticle.app.model.PairingCredentials
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.UserInterventionDecision
import com.reticle.app.pairing.PayloadDecodeResult
import com.reticle.app.pairing.QrScannerAvailability
import com.reticle.app.pairing.SonyPayloadDecoder
import com.reticle.app.service.CaptureForegroundService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PrototypeFormState(
    val ssidInput: String = "",
    val passwordInput: String = "",
    val pairingBanner: String? = null,
    val fallbackToManualNotice: String? = null,
    val isDiscovering: Boolean = false,
    val discoveryResult: CameraDiscoveryResult? = null,
    val mode: CaptureMode = CaptureMode.INTERVAL,
    val targetFramesInput: String = "5",
    val intervalSecondsInput: String = "5",
    val rawConfirmedOnCamera: Boolean = false,
    val requireRaw: Boolean = true,
    val autoRefillImmediate: Boolean = true,
    val useDebugSimulator: Boolean = false,
    val debugSimEndpoint: String? = null,
    val showDiagnostics: Boolean = false,
    val pendingUiReconnectFlow: Boolean = false,
)

/**
 * Lifecycle-aware ViewModel projecting state from Reticle's subsystems.
 *
 * Strictly obeys Section 4:
 * - Never executes camera RPCs on the UI thread or owns the engine worker.
 * - Never independently mutates capture engine states.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as ReticleApplication
    private val connectionManager = app.connectionManager
    private val pythonBridge = app.pythonBridge
    private val coordinator = app.sessionCoordinator
    private val notificationController = app.notificationController
    private val qrScanner = app.qrScannerCoordinator
    private val diagnosticLog = app.diagnosticLog

    val serviceState: StateFlow<ForegroundServiceState> = coordinator.serviceState
    val sessionSnapshot: StateFlow<SessionSnapshot> = coordinator.sessionSnapshot
    val connectionSnapshot: StateFlow<ConnectionSnapshot> = connectionManager.snapshot
    val notificationStatus: StateFlow<NotificationDeliveryStatus> = notificationController.deliveryStatus
    val qrAvailability: StateFlow<QrScannerAvailability> = qrScanner.availability
    val diagnosticEntries: StateFlow<List<DiagnosticEntry>> = diagnosticLog.entries

    private val _diagnostics = MutableStateFlow(RuntimeDiagnostics())
    val diagnostics: StateFlow<RuntimeDiagnostics> = _diagnostics.asStateFlow()

    private val _form = MutableStateFlow(PrototypeFormState())
    val form: StateFlow<PrototypeFormState> = _form.asStateFlow()

    init {
        initializeRuntimeAsync()
        checkQrModuleWhileOnline()
        observeConnectionForDiscovery()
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

                    ConnectionState.DISCONNECTED, ConnectionState.LOST -> {
                        _form.update {
                            if (it.pairingBanner?.startsWith("Waiting for Android Wi-Fi approval") == true) {
                                it.copy(pairingBanner = null)
                            } else {
                                it
                            }
                        }
                    }

                    else -> Unit
                }
            }
        }
    }

    fun refreshDiagnostics() {
        notificationController.refreshCapabilities()
        _diagnostics.value = pythonBridge.currentDiagnostics()
    }

    fun updateSsid(value: String) = _form.update { it.copy(ssidInput = value) }
    fun updatePassword(value: String) = _form.update { it.copy(passwordInput = value) }
    fun updateMode(mode: CaptureMode) = _form.update { it.copy(mode = mode) }
    fun updateTargetFrames(value: String) = _form.update { it.copy(targetFramesInput = value) }
    fun updateIntervalSeconds(value: String) = _form.update { it.copy(intervalSecondsInput = value) }
    fun updateRawConfirmed(confirmed: Boolean) = _form.update { it.copy(rawConfirmedOnCamera = confirmed) }
    fun updateRequireRaw(requireRaw: Boolean) = _form.update { it.copy(requireRaw = requireRaw) }
    fun updateAutoRefillImmediate(autoRefill: Boolean) = _form.update { it.copy(autoRefillImmediate = autoRefill) }
    fun toggleDiagnostics() = _form.update { it.copy(showDiagnostics = !it.showDiagnostics) }

    fun toggleDebugSimulator(enabled: Boolean) {
        if (!BuildConfig.ENABLE_DEBUG_SIMULATOR) return
        _form.update {
            it.copy(
                useDebugSimulator = enabled,
                discoveryResult = null,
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
                _form.update { it.copy(debugSimEndpoint = null, discoveryResult = null) }
            }
        }
    }

    // ---- Pairing workflow (Diagram 09)

    fun connectManual() {
        val current = _form.value
        when (val result = SonyPayloadDecoder.validateManual(current.ssidInput, current.passwordInput)) {
            is PayloadDecodeResult.Supported -> beginPairing(result.credentials)
            is PayloadDecodeResult.Unsupported -> _form.update {
                it.copy(fallbackToManualNotice = result.reason)
            }
        }
    }

    fun scanQrCode() {
        viewModelScope.launch {
            _form.update { it.copy(pairingBanner = "Launching Google Code Scanner…", fallbackToManualNotice = null) }
            when (val decoded = qrScanner.scanAndDecode()) {
                is PayloadDecodeResult.Supported -> {
                    _form.update {
                        it.copy(
                            ssidInput = decoded.credentials.ssid,
                            passwordInput = "",
                            pairingBanner = "QR decoded for '${decoded.credentials.ssid}' (unverified on hardware until tested)",
                        )
                    }
                    beginPairing(decoded.credentials)
                }

                is PayloadDecodeResult.Unsupported -> {
                    _form.update {
                        it.copy(
                            pairingBanner = null,
                            fallbackToManualNotice = decoded.reason,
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
                        pairingBanner = "NFC decoded for '${result.credentials.ssid}' (unverified on hardware until tested)",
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
        _form.update {
            it.copy(
                fallbackToManualNotice = null,
                discoveryResult = null,
                pairingBanner = "Waiting for Android Wi-Fi approval for '${credentials.ssid}'…",
            )
        }
        connectionManager.connectForPairing(credentials)
    }

    fun abandonPairing() {
        connectionManager.release("Pairing abandoned by user")
        _form.update {
            it.copy(
                discoveryResult = null,
                pairingBanner = "Pairing released",
            )
        }
    }

    fun discoverAndVerifyCamera(
        endpointOverride: String? = null,
        simulated: Boolean = _form.value.useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR,
    ) {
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
            _form.update {
                it.copy(
                    isDiscovering = false,
                    discoveryResult = result,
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

    fun startCaptureSession() {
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

    companion object {
        private const val TAG = "MainViewModel"
    }
}
