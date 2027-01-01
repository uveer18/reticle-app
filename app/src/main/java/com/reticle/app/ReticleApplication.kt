package com.reticle.app

import android.app.Application
import com.reticle.app.bridge.ChaquopyEngineBridge
import com.reticle.app.bridge.PythonEngineBridge
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.network.AndroidPlatformNetworkAdapter
import com.reticle.app.network.CameraConnectionManager
import com.reticle.app.network.PlatformNetworkAdapter
import com.reticle.app.notification.SessionNotificationController
import com.reticle.app.pairing.NfcPairingHandler
import com.reticle.app.pairing.QrScannerCoordinator
import com.reticle.app.preferences.ReticlePreferencesRepository
import com.reticle.app.service.SessionCoordinator
import com.reticle.app.service.SessionHistory

/**
 * Single-process application container wiring Reticle's Phase 3A subsystems.
 *
 * Activity recreation never creates a second connection manager, Python bridge,
 * or foreground-service coordinator.
 */
open class ReticleApplication : Application() {

    lateinit var diagnosticLog: DiagnosticLog
        private set
    lateinit var connectionManager: CameraConnectionManager
        private set
    lateinit var pythonBridge: PythonEngineBridge
        private set
    lateinit var notificationController: SessionNotificationController
        private set
    lateinit var history: SessionHistory
        private set
    lateinit var sessionCoordinator: SessionCoordinator
        private set
    lateinit var qrScannerCoordinator: QrScannerCoordinator
        private set
    lateinit var nfcPairingHandler: NfcPairingHandler
        private set
    lateinit var preferencesRepository: ReticlePreferencesRepository
        private set

    protected open fun createPlatformNetworkAdapter(): PlatformNetworkAdapter =
        AndroidPlatformNetworkAdapter(this)

    protected open fun createPythonBridge(): PythonEngineBridge =
        ChaquopyEngineBridge(
            appContext = this,
            diagnosticLog = diagnosticLog,
        )

    override fun onCreate() {
        super.onCreate()
        diagnosticLog = DiagnosticLog.create(this)
        preferencesRepository = ReticlePreferencesRepository.create(this)
        connectionManager = CameraConnectionManager(
            adapter = createPlatformNetworkAdapter(),
            diagnosticLog = diagnosticLog,
        )
        pythonBridge = createPythonBridge()
        notificationController = SessionNotificationController(
            appContext = this,
            diagnosticLog = diagnosticLog,
        )
        history = SessionHistory(this)
        sessionCoordinator = SessionCoordinator(
            clockMs = android.os.SystemClock::elapsedRealtime,
            record = history::record,
            connectionManager = connectionManager,
            pythonBridge = pythonBridge,
            diagnosticLog = diagnosticLog,
        )
        qrScannerCoordinator = QrScannerCoordinator(
            context = this,
            diagnosticLog = diagnosticLog,
        )
        nfcPairingHandler = NfcPairingHandler(diagnosticLog = diagnosticLog)
        diagnosticLog.info("ReticleApp", "Application container initialized")
    }
}
