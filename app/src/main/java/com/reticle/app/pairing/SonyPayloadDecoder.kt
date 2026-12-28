package com.reticle.app.pairing

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.reticle.app.model.PairingCredentials
import com.reticle.app.model.PairingSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

sealed class PayloadDecodeResult {
    data class Supported(val credentials: PairingCredentials) : PayloadDecodeResult()
    data class Unsupported(val reason: String, val fallbackToManual: Boolean = true) : PayloadDecodeResult()
}

/**
 * Decodes Sony camera QR and NFC pairing payloads into common [PairingCredentials].
 *
 * Supported candidate formats (must be verified against physical Sony A7 II payloads
 * before claiming hardware compatibility; unsupported formats safely fall back to
 * manual SSID + password entry per Diagram 09):
 *
 * 1. Sony QR / Text format: `W01:S:<ssid>;P:<password>;C:<caps>;M:<mac/model>;`
 * 2. Standard Wi-Fi QR format: `WIFI:T:WPA;S:<ssid>;P:<password>;;`
 * 3. NFC WFA Wi-Fi Simple Configuration (`application/vnd.wfa.wsc`) binary TLV:
 *    - Credential container `0x100E` (optional wrapper)
 *    - SSID attribute `0x1045`
 *    - Network Key (password) attribute `0x1027`
 *
 * Security rule (Section 6): never log raw payloads or extracted passwords.
 */
object SonyPayloadDecoder {

    private const val WSC_MIME_TYPE = "application/vnd.wfa.wsc"
    private const val WSC_ATTR_CREDENTIAL = 0x100E
    private const val WSC_ATTR_SSID = 0x1045
    private const val WSC_ATTR_NETWORK_KEY = 0x1027

    fun validateManual(ssidRaw: String, passwordRaw: String): PayloadDecodeResult {
        val ssid = ssidRaw.trim()
        val password = passwordRaw
        if (ssid.isEmpty()) {
            return PayloadDecodeResult.Unsupported("Wi-Fi SSID cannot be empty", fallbackToManual = true)
        }
        if (password.length < 8) {
            return PayloadDecodeResult.Unsupported(
                "WPA2 Wi-Fi passphrase must be at least 8 characters",
                fallbackToManual = true,
            )
        }
        return PayloadDecodeResult.Supported(
            PairingCredentials(
                ssid = ssid,
                password = password,
                source = PairingSource.MANUAL,
                hardwareVerifiedFormat = true,
            )
        )
    }

    fun decodeQrPayload(rawText: String?): PayloadDecodeResult {
        if (rawText.isNullOrBlank()) {
            return PayloadDecodeResult.Unsupported("Empty QR payload; use manual pairing")
        }
        val trimmed = rawText.trim()
        return when {
            trimmed.startsWith("W01:", ignoreCase = true) -> decodeSonyW01(trimmed, PairingSource.QR)
            trimmed.startsWith("WIFI:", ignoreCase = true) -> decodeStandardWifiQr(trimmed, PairingSource.QR)
            else -> PayloadDecodeResult.Unsupported(
                "Unrecognized QR format (expected Sony W01 or standard WIFI payload); enter SSID and password manually"
            )
        }
    }

    fun decodeNdefMessage(message: NdefMessage?): PayloadDecodeResult {
        if (message == null || message.records.isEmpty()) {
            return PayloadDecodeResult.Unsupported("Empty NFC NDEF message; use manual pairing")
        }
        for (record in message.records) {
            val result = decodeNdefRecord(record)
            if (result is PayloadDecodeResult.Supported) {
                return result
            }
        }
        return PayloadDecodeResult.Unsupported(
            "NFC tag did not contain a supported WSC (application/vnd.wfa.wsc) or Sony W01 credential record " +
                "(records=${describeNdefStructure(message)}); enter SSID and password manually"
        )
    }

    /** Non-secret structural summary (TNF + MIME/RTD type + byte length only; never payload bytes). */
    internal fun describeNdefStructure(message: NdefMessage): String {
        return message.records.joinToString(",") { rec ->
            val typeStr = when (rec.tnf) {
                NdefRecord.TNF_MIME_MEDIA, NdefRecord.TNF_EXTERNAL_TYPE ->
                    String(rec.type, StandardCharsets.US_ASCII)
                NdefRecord.TNF_WELL_KNOWN -> "RTD:${rec.type.joinToString("") { "%02x".format(it) }}"
                else -> "TNF:${rec.tnf}"
            }
            "$typeStr(${rec.payload?.size ?: 0}B)"
        }
    }

    fun decodeNdefRecord(record: NdefRecord): PayloadDecodeResult {
        val mime = if (record.tnf == NdefRecord.TNF_MIME_MEDIA) {
            String(record.type, StandardCharsets.US_ASCII).lowercase()
        } else {
            null
        }
        if (mime == WSC_MIME_TYPE) {
            return decodeWscPayload(record.payload)
        }

        // Some Sony firmware / tags embed a W01 text string inside NDEF Text or custom MIME records.
        val text = extractTextPayload(record)
        if (text != null) {
            if (text.startsWith("W01:", ignoreCase = true)) {
                return decodeSonyW01(text, PairingSource.NFC)
            }
            if (text.startsWith("WIFI:", ignoreCase = true)) {
                return decodeStandardWifiQr(text, PairingSource.NFC)
            }
        }
        return PayloadDecodeResult.Unsupported("Unsupported NFC record type; use manual pairing")
    }

    internal fun decodeWscPayload(payload: ByteArray?): PayloadDecodeResult {
        if (payload == null || payload.size < 4) {
            return PayloadDecodeResult.Unsupported("Malformed WSC NFC payload; use manual pairing")
        }
        var ssid: String? = null
        var password: String? = null

        fun parseTlvBlock(bytes: ByteArray, offset: Int, length: Int) {
            val buf = ByteBuffer.wrap(bytes, offset, length).order(ByteOrder.BIG_ENDIAN)
            while (buf.remaining() >= 4) {
                val type = buf.short.toInt() and 0xFFFF
                val len = buf.short.toInt() and 0xFFFF
                if (len < 0 || len > buf.remaining()) break
                val startPos = buf.position()
                when (type) {
                    WSC_ATTR_CREDENTIAL -> parseTlvBlock(bytes, startPos, len)
                    WSC_ATTR_SSID -> {
                        val raw = ByteArray(len)
                        buf.get(raw)
                        ssid = String(raw, StandardCharsets.UTF_8).trim()
                        continue
                    }
                    WSC_ATTR_NETWORK_KEY -> {
                        val raw = ByteArray(len)
                        buf.get(raw)
                        password = String(raw, StandardCharsets.UTF_8)
                        continue
                    }
                }
                buf.position(startPos + len)
            }
        }

        parseTlvBlock(payload, 0, payload.size)

        val resolvedSsid = ssid
        val resolvedPass = password
        if (resolvedSsid.isNullOrBlank() || resolvedPass.isNullOrEmpty()) {
            return PayloadDecodeResult.Unsupported(
                "NFC WSC record missing SSID or network key; use manual pairing"
            )
        }
        return PayloadDecodeResult.Supported(
            PairingCredentials(
                ssid = resolvedSsid,
                password = resolvedPass,
                source = PairingSource.NFC,
                hardwareVerifiedFormat = false,
            )
        )
    }

    internal fun decodeSonyW01(payload: String, source: PairingSource): PayloadDecodeResult {
        val body = payload.substring(4)
        val fields = parseEscapedKeyValueSegments(body)
        val rawS = fields["S"]?.trim()
        val password = fields["P"]
        val rawC = fields["C"]?.trim()?.takeIf { it.isNotEmpty() }
        val rawM = fields["M"]?.trim()?.takeIf { it.isNotEmpty() }

        val modelHint = pickSonyModelField(rawC, rawM)
        val resolvedSsid = resolveSonyDirectSsid(rawS, modelHint)

        if (resolvedSsid.isNullOrBlank() || password.isNullOrEmpty()) {
            return PayloadDecodeResult.Unsupported(
                "Sony W01 payload missing SSID or passphrase (keys=${fields.keys.sorted()}); enter credentials manually"
            )
        }
        return PayloadDecodeResult.Supported(
            PairingCredentials(
                ssid = resolvedSsid,
                password = password,
                source = source,
                modelHint = modelHint,
                hardwareVerifiedFormat = false,
            )
        )
    }

    /**
     * Sony Smart Remote Control W01 QR codes encode only the 4-character suffix
     * in `S:` (e.g. `fEE0`) and the camera model in `C:` or `M:` (e.g. `ILCE-7M2`),
     * while the broadcast Wi-Fi Direct SSID is `DIRECT-<S>:<Model>` (e.g. `DIRECT-fEE0:ILCE-7M2`).
     */
    private fun resolveSonyDirectSsid(rawS: String?, modelHint: String?): String? {
        if (rawS.isNullOrBlank()) return null
        if (rawS.startsWith("DIRECT-", ignoreCase = true)) return rawS
        if (!modelHint.isNullOrBlank()) {
            return "DIRECT-$rawS:$modelHint"
        }
        return rawS
    }

    private fun pickSonyModelField(rawC: String?, rawM: String?): String? {
        val macRegex = Regex("^[0-9A-Fa-f]{12}$|^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
        val shortCodeRegex = Regex("^[0-9A-Fa-f]{1,4}$")
        fun isLikelyModel(value: String?): Boolean {
            if (value.isNullOrBlank()) return false
            if (macRegex.matches(value) || shortCodeRegex.matches(value)) return false
            return value.any { it.isLetter() }
        }
        return when {
            isLikelyModel(rawC) -> rawC
            isLikelyModel(rawM) -> rawM
            else -> null
        }
    }

    internal fun decodeStandardWifiQr(payload: String, source: PairingSource): PayloadDecodeResult {
        val body = payload.substring(5)
        val fields = parseEscapedKeyValueSegments(body)
        val ssid = fields["S"]?.trim()
        val password = fields["P"]
        if (ssid.isNullOrBlank() || password.isNullOrEmpty()) {
            return PayloadDecodeResult.Unsupported(
                "Wi-Fi QR payload missing SSID or password; enter credentials manually"
            )
        }
        return PayloadDecodeResult.Supported(
            PairingCredentials(
                ssid = ssid,
                password = password,
                source = source,
                hardwareVerifiedFormat = false,
            )
        )
    }

    private fun extractTextPayload(record: NdefRecord): String? {
        val payload = record.payload ?: return null
        if (payload.isEmpty()) return null
        return if (record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)) {
            val status = payload[0].toInt() and 0xFF
            val langLen = status and 0x3F
            if (1 + langLen > payload.size) return null
            val charset = if ((status and 0x80) == 0) StandardCharsets.UTF_8 else StandardCharsets.UTF_16
            String(payload, 1 + langLen, payload.size - 1 - langLen, charset).trim()
        } else {
            String(payload, StandardCharsets.UTF_8).trim()
        }
    }

    private fun parseEscapedKeyValueSegments(body: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val token = StringBuilder()
        var escaped = false

        fun flushToken() {
            val part = token.toString()
            token.setLength(0)
            val colon = part.indexOf(':')
            if (colon > 0) {
                val key = part.substring(0, colon).trim().uppercase()
                val value = part.substring(colon + 1)
                if (key.isNotEmpty() && key !in result) {
                    result[key] = value
                }
            }
        }

        for (ch in body) {
            if (escaped) {
                token.append(ch)
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == ';') {
                flushToken()
            } else {
                token.append(ch)
            }
        }
        if (token.isNotEmpty()) {
            flushToken()
        }
        return result
    }
}
