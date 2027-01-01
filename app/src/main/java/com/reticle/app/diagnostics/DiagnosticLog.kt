package com.reticle.app.diagnostics

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.ArrayDeque

data class DiagnosticEntry(
    val timestampIso: String,
    val level: String,
    val tag: String,
    val message: String,
)

/**
 * Bounded local structured diagnostic logger.
 *
 * Strictly local-only (no telemetry/cloud). Retains at most [MAX_MEMORY_ENTRIES]
 * in RAM and rotates a bounded JSONL file under app-private storage.
 *
 * Security invariant (Section 6): never logs Wi-Fi passwords, credential-bearing
 * QR strings, or NFC credential bytes.
 */
class DiagnosticLog(
    private val logDir: File? = null,
) {
    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEntry>(MAX_MEMORY_ENTRIES)
    private val _entries = MutableStateFlow<List<DiagnosticEntry>>(emptyList())
    val entries: StateFlow<List<DiagnosticEntry>> = _entries.asStateFlow()

    fun info(tag: String, message: String) = append("INFO", tag, message)
    fun warn(tag: String, message: String) = append("WARN", tag, message)
    fun error(tag: String, message: String) = append("ERROR", tag, message)

    private fun append(level: String, tag: String, rawMessage: String) {
        val message = sanitize(rawMessage)
        val entry = DiagnosticEntry(
            timestampIso = Instant.now().toString(),
            level = level,
            tag = tag,
            message = message,
        )
        val snapshot: List<DiagnosticEntry>
        synchronized(lock) {
            if (buffer.size >= MAX_MEMORY_ENTRIES) {
                buffer.removeFirst()
            }
            buffer.addLast(entry)
            snapshot = buffer.toList()
            writeToFileLocked(entry)
        }
        _entries.value = snapshot
    }

    private fun writeToFileLocked(entry: DiagnosticEntry) {
        val dir = logDir ?: return
        try {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val activeFile = File(dir, ACTIVE_LOG_NAME)
            if (activeFile.exists() && activeFile.length() >= MAX_LOG_FILE_BYTES) {
                val backup = File(dir, BACKUP_LOG_NAME)
                if (backup.exists()) backup.delete()
                activeFile.renameTo(backup)
            }
            val line = JSONObject()
                .put("ts", entry.timestampIso)
                .put("level", entry.level)
                .put("tag", entry.tag)
                .put("msg", entry.message)
                .toString()
            activeFile.appendText(line + "\n")
        } catch (_: Throwable) {
            // Logging must never crash capture execution.
        }
    }

    companion object {
        const val MAX_MEMORY_ENTRIES = 300
        const val MAX_LOG_FILE_BYTES = 256L * 1024L
        private const val ACTIVE_LOG_NAME = "reticle-diag.jsonl"
        private const val BACKUP_LOG_NAME = "reticle-diag.prev.jsonl"

        fun create(context: Context): DiagnosticLog =
            DiagnosticLog(File(context.filesDir, "logs"))

        /** Defensive redaction against accidental credential leakage. */
        internal fun sanitize(message: String): String {
            return message
                .replace(Regex("(?i)(password|passphrase|key|psk)\\s*[:=]\\s*[^,;\\s]+"), "$1=[REDACTED]")
                .replace(Regex("(?i)(^|[;\\s])(P:)[^;]+"), "$1$2[REDACTED]")
                .replace(Regex("(?i)WIFI:[^\\s]+"), "WIFI:[REDACTED]")
        }
    }
}

object MemoryMetricsSampler {
    val processStartElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()

    fun sampleJavaHeapMb(): Double {
        val rt = Runtime.getRuntime()
        val usedBytes = rt.totalMemory() - rt.freeMemory()
        return (usedBytes.toDouble() / (1024.0 * 1024.0))
    }

    fun sampleTotalPssMb(): Double {
        return try {
            val info = Debug.MemoryInfo()
            Debug.getMemoryInfo(info)
            info.totalPss.toDouble() / 1024.0
        } catch (_: Throwable) {
            0.0
        }
    }
}
