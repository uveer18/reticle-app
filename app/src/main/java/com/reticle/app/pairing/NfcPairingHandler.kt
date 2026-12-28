package com.reticle.app.pairing

import android.app.Activity
import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.os.Build
import com.reticle.app.diagnostics.DiagnosticLog

/**
 * Extracts NFC NDEF messages from foreground tag intents and delegates to
 * [SonyPayloadDecoder]. Never logs raw credential bytes.
 */
class NfcPairingHandler(
    private val diagnosticLog: DiagnosticLog,
) {
    fun isNfcSupported(activity: Activity): Boolean =
        NfcAdapter.getDefaultAdapter(activity) != null

    fun isNfcEnabled(activity: Activity): Boolean =
        NfcAdapter.getDefaultAdapter(activity)?.isEnabled == true

    fun enableReaderMode(activity: Activity, onDecoded: (PayloadDecodeResult) -> Unit) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        if (!adapter.isEnabled) return
        val flags = NfcAdapter.FLAG_READER_NFC_A or
            NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_NFC_F or
            NfcAdapter.FLAG_READER_NFC_V
        try {
            adapter.enableReaderMode(
                activity,
                { tag ->
                    val ndef = android.nfc.tech.Ndef.get(tag)
                    val message = try {
                        ndef?.cachedNdefMessage ?: run {
                            ndef?.connect()
                            val msg = ndef?.ndefMessage
                            ndef?.close()
                            msg
                        }
                    } catch (_: Throwable) {
                        null
                    }
                    val result = SonyPayloadDecoder.decodeNdefMessage(message)
                    logDecodeSummary(result)
                    activity.runOnUiThread { onDecoded(result) }
                },
                flags,
                null,
            )
        } catch (t: Throwable) {
            diagnosticLog.warn(TAG, "NFC reader mode unavailable: ${t.javaClass.simpleName}")
        }
    }

    fun disableReaderMode(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        try {
            adapter.disableReaderMode(activity)
        } catch (_: Throwable) {
        }
    }

    fun handleNfcIntent(intent: Intent?): PayloadDecodeResult? {
        if (intent == null) return null
        val action = intent.action ?: return null
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED && action != NfcAdapter.ACTION_TAG_DISCOVERED) {
            return null
        }
        val rawMessages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
        }
        val first = rawMessages?.firstOrNull() as? NdefMessage
        val result = SonyPayloadDecoder.decodeNdefMessage(first)
        logDecodeSummary(result)
        return result
    }

    private fun logDecodeSummary(result: PayloadDecodeResult) {
        when (result) {
            is PayloadDecodeResult.Supported ->
                diagnosticLog.info(TAG, "Decoded NFC credentials for SSID '${result.credentials.ssid}' (unverified on hardware until tested)")
            is PayloadDecodeResult.Unsupported ->
                diagnosticLog.warn(TAG, "NFC payload unsupported: ${result.reason}")
        }
    }

    companion object {
        private const val TAG = "NfcPairing"
    }
}
