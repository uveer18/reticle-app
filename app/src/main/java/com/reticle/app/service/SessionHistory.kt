package com.reticle.app.service

import android.content.Context
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

// Deliberately exclude network addresses, camera identifiers, credentials and diagnostic text.
data class HistoryEntry(
    val id: String, val startMs: Long, val durationMs: Long, val mode: CaptureMode,
    val interval: Double?, val target: Int, val finalized: Int, val acknowledged: Int,
    val failed: Int, val ambiguous: Int, val simulated: Boolean, val completed: Boolean,
) {
    constructor(start: Long, config: SessionConfig, snapshot: SessionSnapshot) : this(
        snapshot.sessionId, start, (snapshot.elapsedSeconds * 1000).toLong(),
        config.mode, config.intervalSeconds.takeIf { config.mode == CaptureMode.INTERVAL },
        config.targetFrames, snapshot.finalizedFrames, snapshot.acknowledged, snapshot.failed,
        snapshot.ambiguous, snapshot.isSimulated, snapshot.sessionState == "COMPLETED",
    )

    fun encode() = JSONArray().put(id).put(startMs).put(durationMs).put(mode.name)
        .put(interval).put(target).put(finalized).put(acknowledged).put(failed).put(ambiguous)
        .put(simulated).put(completed)

    companion object {
        fun decode(row: JSONArray) = HistoryEntry(
            row.getString(0), row.getLong(1), row.getLong(2), CaptureMode.valueOf(row.getString(3)),
            if (row.isNull(4)) null else row.getDouble(4), row.getInt(5), row.getInt(6),
            row.getInt(7), row.getInt(8), row.getInt(9), row.getBoolean(10), row.getBoolean(11),
        )
    }
}

class SessionHistory(context: Context) {
    private val prefs = context.getSharedPreferences("session_history", Context.MODE_PRIVATE)
    private val records = MutableStateFlow(load())
    val entries = records.asStateFlow()

    private fun load(): List<HistoryEntry> {
        val rows = runCatching { JSONArray(prefs.getString("runs_v1", "[]")) }.getOrNull()
            ?: return emptyList()
        return (0 until rows.length()).mapNotNull { index ->
            runCatching { HistoryEntry.decode(rows.getJSONArray(index)) }.getOrNull()
        }
    }

    @Synchronized
    fun record(entry: HistoryEntry) {
        val updated = (listOf(entry) + records.value.filterNot { it.id == entry.id }).take(100)
        val rows = JSONArray()
        updated.forEach { rows.put(it.encode()) }
        prefs.edit().putString("runs_v1", rows.toString()).apply()
        records.value = updated
    }
}
