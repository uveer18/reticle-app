package com.reticle.app

import android.app.Application
import com.reticle.app.bridge.ChaquopyEngineBridge
import com.reticle.app.bridge.PythonEngineBridge
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.network.AndroidPlatformNetworkAdapter
import com.reticle.app.network.CameraConnectionManager
import com.reticle.app.notification.SessionNotificationController
import com.reticle.app.pairing.NfcPairingHandler
import com.reticle.app.pairing.QrScannerCoordinator
import com.reticle.app.service.SessionCoordinator

/**
 * Single-process application container wiring Reticle's Phase 3A subsystems.
 *
 * Activity recreation never creates a second connection manager, Python bridge,
 * or foreground-service coordinator.
 */
class ReticleApplication : Application() {

    lateinit var diagnosticLog: DiagnosticLog
        private set
    lateinit var connectionManager: CameraConnectionManager
        private set
    lateinit var pythonBridge: PythonEngineBridge
        private set
    lateinit var notificationController: SessionNotificationController
        private set
    lateinit var sessionCoordinator: SessionCoordinator
        private set
    lateinit var qrScannerCoordinator: QrScannerCoordinator
        private set
    lateinit var nfcPairingHandler: NfcPairingHandler
        private set

    override fun onCreate() {
        super.onCreate()
        diagnosticLog = DiagnosticLog.create(this)
        connectionManager = CameraConnectionManager(
            adapter = AndroidPlatformNetworkAdapter(this),
            diagnosticLog = diagnosticLog,
        )
        pythonBridge = ChaquopyEngineBridge(
            appContext = this,
            diagnosticLog = diagnosticLog,
        )
        notificationController = SessionNotificationController(
            appContext = this,
            diagnosticLog = diagnosticLog,
        )
        sessionCoordinator = SessionCoordinator(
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
