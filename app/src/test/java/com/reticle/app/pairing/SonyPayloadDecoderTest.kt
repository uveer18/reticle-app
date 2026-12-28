package com.reticle.app.pairing

import android.nfc.NdefMessage
import android.nfc.NdefRecord
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.PairingCredentials
import com.reticle.app.model.PairingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SonyPayloadDecoderTest {

    @Test
    fun decodesSonyW01QrPayload() {
        val raw = "W01:S:DIRECT-a1B2:ILCE-7M2;P:SuperSecret123;C:01;M:AA:BB:CC:DD:EE:FF;"
        val result = SonyPayloadDecoder.decodeQrPayload(raw)
        assertTrue(result is PayloadDecodeResult.Supported)
        val creds = (result as PayloadDecodeResult.Supported).credentials
        assertEquals("DIRECT-a1B2:ILCE-7M2", creds.ssid)
        assertEquals("SuperSecret123", creds.password)
        assertEquals(PairingSource.QR, creds.source)
        assertFalse(creds.hardwareVerifiedFormat)
        // Password must never appear in toString()
        assertFalse(creds.toString().contains("SuperSecret123"))
    }

    @Test
    fun decodesStandardWifiQrPayload() {
        val raw = "WIFI:T:WPA;S:DIRECT-x9Y8\\:ILCE-7M2;P:CameraPass99;;"
        val result = SonyPayloadDecoder.decodeQrPayload(raw)
        assertTrue(result is PayloadDecodeResult.Supported)
        val creds = (result as PayloadDecodeResult.Supported).credentials
        assertEquals("DIRECT-x9Y8:ILCE-7M2", creds.ssid)
        assertEquals("CameraPass99", creds.password)
    }

    @Test
    fun unsupportedQrFallsBackToManual() {
        val result = SonyPayloadDecoder.decodeQrPayload("https://sony.net/unsupported")
        assertTrue(result is PayloadDecodeResult.Unsupported)
        assertTrue((result as PayloadDecodeResult.Unsupported).fallbackToManual)
    }

    @Test
    fun decodesNfcWscBinaryTlvPayload() {
        val inner = ByteArrayOutputStream()
        writeTlv(inner, 0x1045, "DIRECT-nfc1:ILCE-7M2".toByteArray(StandardCharsets.UTF_8))
        writeTlv(inner, 0x1027, "NfcPassphrase88".toByteArray(StandardCharsets.UTF_8))
        val outer = ByteArrayOutputStream()
        writeTlv(outer, 0x100E, inner.toByteArray())

        val record = NdefRecord.createMime("application/vnd.wfa.wsc", outer.toByteArray())
        val message = NdefMessage(arrayOf(record))

        val result = SonyPayloadDecoder.decodeNdefMessage(message)
        assertTrue(result is PayloadDecodeResult.Supported)
        val creds = (result as PayloadDecodeResult.Supported).credentials
        assertEquals("DIRECT-nfc1:ILCE-7M2", creds.ssid)
        assertEquals("NfcPassphrase88", creds.password)
        assertEquals(PairingSource.NFC, creds.source)
    }

    @Test
    fun unsupportedNfcFallsBackToManual() {
        val record = NdefRecord.createUri("https://example.com/camera")
        val result = SonyPayloadDecoder.decodeNdefMessage(NdefMessage(arrayOf(record)))
        assertTrue(result is PayloadDecodeResult.Unsupported)
    }

    @Test
    fun manualValidationRejectsShortPassphrase() {
        val shortPass = SonyPayloadDecoder.validateManual("DIRECT-1234:ILCE-7M2", "12345")
        assertTrue(shortPass is PayloadDecodeResult.Unsupported)

        val valid = SonyPayloadDecoder.validateManual("DIRECT-1234:ILCE-7M2", "12345678")
        assertTrue(valid is PayloadDecodeResult.Supported)
        assertEquals(PairingSource.MANUAL, (valid as PayloadDecodeResult.Supported).credentials.source)
    }

    @Test
    fun diagnosticLogRedactsSecrets() {
        val sanitized = DiagnosticLog.sanitize("Connecting password=MySecret99 P:HiddenPass; done")
        assertFalse(sanitized.contains("MySecret99"))
        assertFalse(sanitized.contains("HiddenPass"))
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    private fun writeTlv(out: ByteArrayOutputStream, type: Int, value: ByteArray) {
        val header = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN)
            .putShort(type.toShort())
            .putShort(value.size.toShort())
            .array()
        out.write(header)
        out.write(value)
    }
}
