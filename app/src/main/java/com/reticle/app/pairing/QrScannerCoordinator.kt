package com.reticle.app.pairing

import android.content.Context
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.reticle.app.diagnostics.DiagnosticLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await

enum class QrScannerAvailability {
    UNKNOWN,
    CHECKING,
    READY,
    INSTALLING,
    UNAVAILABLE,
}

/**
 * Coordinates Google Code Scanner without requesting a direct CAMERA permission.
 *
 * Section 6 requirement: check and prepare module availability while the device
 * still has internet connectivity BEFORE joining the camera's offline Wi-Fi AP.
 * Never logs raw QR credential payloads.
 */
class QrScannerCoordinator(
    private val context: Context,
    private val diagnosticLog: DiagnosticLog,
) {
    private val options = GmsBarcodeScannerOptions.Builder()
        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
        .enableAutoZoom()
        .build()

    private val _availability = MutableStateFlow(QrScannerAvailability.UNKNOWN)
    val availability: StateFlow<QrScannerAvailability> = _availability.asStateFlow()

    suspend fun ensureModuleAvailable(requestInstallIfMissing: Boolean = true): QrScannerAvailability {
        _availability.value = QrScannerAvailability.CHECKING
        return try {
            val scanner = GmsBarcodeScanning.getClient(context, options)
            val moduleInstall = ModuleInstall.getClient(context)
            val response = moduleInstall.areModulesAvailable(scanner).await()
            if (response.areModulesAvailable()) {
                _availability.value = QrScannerAvailability.READY
                diagnosticLog.info(TAG, "Google Code Scanner module is ready")
                QrScannerAvailability.READY
            } else if (requestInstallIfMissing) {
                _availability.value = QrScannerAvailability.INSTALLING
                diagnosticLog.info(TAG, "Requesting Google Code Scanner module installation while online")
                val installReq = ModuleInstallRequest.newBuilder().addApi(scanner).build()
                moduleInstall.installModules(installReq).await()
                val recheck = moduleInstall.areModulesAvailable(scanner).await()
                val state = if (recheck.areModulesAvailable()) {
                    QrScannerAvailability.READY
                } else {
                    QrScannerAvailability.UNAVAILABLE
                }
                _availability.value = state
                state
            } else {
                _availability.value = QrScannerAvailability.UNAVAILABLE
                QrScannerAvailability.UNAVAILABLE
            }
        } catch (t: Throwable) {
            diagnosticLog.warn(TAG, "Google Code Scanner module check failed: ${t.javaClass.simpleName}")
            _availability.value = QrScannerAvailability.UNAVAILABLE
            QrScannerAvailability.UNAVAILABLE
        }
    }

    suspend fun scanAndDecode(): PayloadDecodeResult {
        return try {
            val scanner = GmsBarcodeScanning.getClient(context, options)
            val barcode = scanner.startScan().await()
            val raw = barcode.rawValue
            // Never log raw QR string (may contain Wi-Fi credentials).
            val result = SonyPayloadDecoder.decodeQrPayload(raw)
            when (result) {
                is PayloadDecodeResult.Supported ->
                    diagnosticLog.info(TAG, "Decoded QR credentials for SSID '${result.credentials.ssid}' (unverified on hardware until tested)")
                is PayloadDecodeResult.Unsupported ->
                    diagnosticLog.warn(TAG, "QR payload unsupported: ${result.reason}")
            }
            result
        } catch (t: Throwable) {
            diagnosticLog.warn(TAG, "QR scan cancelled or unavailable (${t.javaClass.simpleName})")
            PayloadDecodeResult.Unsupported(
                "QR scan cancelled or scanner module unavailable while offline; use manual pairing"
            )
        }
    }

    companion object {
        private const val TAG = "QrScanner"
    }
}
