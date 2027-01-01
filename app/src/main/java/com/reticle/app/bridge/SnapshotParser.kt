package com.reticle.app.bridge

import android.os.SystemClock
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.model.CameraIdentitySnapshot
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.InterventionSnapshot
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.SessionSummarySnapshot
import org.json.JSONObject

object SnapshotParser {

    fun encodeSessionConfig(config: SessionConfig): String {
        return JSONObject().apply {
            put("mode", config.mode.name)
            put("targetFrames", config.targetFrames)
            if (config.intervalSeconds != null) {
                put("intervalSeconds", config.intervalSeconds)
            } else {
                put("intervalSeconds", JSONObject.NULL)
            }
            put("requireRaw", config.requireRaw)
            put("enforceRaw", config.enforceRaw)
            put("rawConfirmedOnCamera", config.rawConfirmedOnCamera)
            put("autoRefillImmediate", config.autoRefillImmediate)
            put("endpointOverride", config.endpointOverride ?: "")
            put("isSimulated", config.effectiveSimulator)
        }.toString()
    }

    fun parseSessionSnapshot(
        jsonText: String,
        nowElapsedMs: Long = safeElapsedRealtimeMs(),
    ): SessionSnapshot {
        val obj = JSONObject(jsonText)
        val identObj = obj.optJSONObject("cameraIdentity")
        val rawObj = obj.optJSONObject("rawValidation")
        val intObj = obj.optJSONObject("intervention")
        val sumObj = obj.optJSONObject("summary")

        val mode = when (obj.optString("mode", "INTERVAL").uppercase()) {
            "IMMEDIATE" -> CaptureMode.IMMEDIATE
            else -> CaptureMode.INTERVAL
        }

        val identity = identObj?.let {
            CameraIdentitySnapshot(
                endpoint = it.optString("endpoint", ""),
                applicationName = it.optNullableString("application_name"),
                apiVersion = it.optNullableString("api_version"),
                modelName = it.optNullableString("model_name"),
                friendlyName = it.optNullableString("friendly_name"),
                udn = it.optNullableString("udn"),
                serialNumber = it.optNullableString("serial_number"),
                stableDeviceId = it.optNullableString("stable_device_id"),
            )
        }

        val intervention = intObj?.let {
            InterventionSnapshot(
                sequence = it.optInt("sequence", 0),
                phase = it.optString("phase", "running"),
                reason = it.optString("reason", "User intervention required"),
                critical = it.optBoolean("critical", false),
                finalizedFrames = it.optInt("finalizedFrames", 0),
                targetFrames = it.optInt("targetFrames", 0),
                activeFrameId = it.optNullableString("activeFrameId"),
            )
        }

        val summary = sumObj?.let {
            val outcomes = it.optJSONObject("outcomes")
            val recovery = it.optJSONObject("recovery")
            val scheduling = it.optJSONObject("scheduling")
            val sumRaw = it.optJSONObject("raw_validation")
            SessionSummarySnapshot(
                finalState = it.optString("final_state", "TERMINATED"),
                mode = it.optString("mode", mode.name),
                targetFrames = it.optInt("target_frames", 0),
                finalizedFrames = it.optInt("finalized_frames", 0),
                acknowledged = outcomes?.optInt("acknowledged", 0) ?: 0,
                failed = outcomes?.optInt("failed", 0) ?: 0,
                ambiguous = outcomes?.optInt("ambiguous", 0) ?: 0,
                retries = it.optInt("retries", 0),
                totalApiRequests = it.optInt("total_api_requests", 0),
                maxApiRequestsPerFrame = it.optInt("max_api_requests_per_frame", 0),
                postAckReadinessFaults = it.optInt("post_ack_readiness_faults", 0),
                recoveryEpisodes = recovery?.optInt("episodes", 0) ?: 0,
                recoveryAttempts = recovery?.optInt("attempts", 0) ?: 0,
                successfulRecoveries = recovery?.optInt("successful", 0) ?: 0,
                userInterventions = recovery?.optInt("user_interventions", 0) ?: 0,
                missedSlots = scheduling?.optInt("missed_slots", 0) ?: 0,
                lateDispatches = scheduling?.optInt("late_dispatches", 0) ?: 0,
                rebasedCount = scheduling?.optInt("rebased_count", 0) ?: 0,
                elapsedSeconds = it.optDouble("elapsed_s", 0.0),
                terminationReason = it.optNullableString("termination_reason"),
                isSimulated = it.optBoolean("simulated", false),
                rawValidationStatus = sumRaw?.optNullableString("status"),
            )
        }

        val estimatedRemaining = if (obj.isNull("estimatedRemainingSeconds")) {
            null
        } else {
            obj.optDouble("estimatedRemainingSeconds")
        }

        val intervalSeconds = if (!obj.has("intervalSeconds") || obj.isNull("intervalSeconds")) {
            null
        } else {
            obj.optDouble("intervalSeconds")
        }

        val nextSlotRemainingSec = if (!obj.has("nextSlotRemainingSeconds") || obj.isNull("nextSlotRemainingSeconds")) {
            null
        } else {
            obj.optDouble("nextSlotRemainingSeconds")
        }

        val nextSlotDeadlineElapsedMs = nextSlotRemainingSec?.let { remSec ->
            if (remSec.isFinite()) nowElapsedMs + (remSec.coerceAtLeast(0.0) * 1000.0).toLong() else null
        }

        return SessionSnapshot(
            sessionId = obj.optString("sessionId", ""),
            sessionState = obj.optString("sessionState", "INITIALIZING"),
            engineState = obj.optString("engineState", "UNKNOWN"),
            schedulerState = obj.optString("schedulerState", "INACTIVE"),
            recoveryState = obj.optString("recoveryState", "INACTIVE"),
            mode = mode,
            intervalSeconds = intervalSeconds,
            nextSlotDeadlineElapsedMs = nextSlotDeadlineElapsedMs,
            targetFrames = obj.optInt("targetFrames", 0),
            finalizedFrames = obj.optInt("finalizedFrames", 0),
            acknowledged = obj.optInt("acknowledged", 0),
            failed = obj.optInt("failed", 0),
            ambiguous = obj.optInt("ambiguous", 0),
            currentFrameId = obj.optNullableString("currentFrameId"),
            activeEndpoint = obj.optNullableString("activeEndpoint"),
            cameraIdentity = identity,
            rawValidationStatus = rawObj?.optNullableString("status"),
            rawValidationDetail = rawObj?.optNullableString("detail"),
            recoveryEpisodes = obj.optInt("recoveryEpisodes", 0),
            recoveryAttempts = obj.optInt("recoveryAttempts", 0),
            currentRecoveryAttempt = obj.optInt("currentRecoveryAttempt", 0),
            intervention = intervention,
            summary = summary,
            elapsedSeconds = obj.optDouble("elapsedSeconds", 0.0),
            estimatedRemainingSeconds = estimatedRemaining,
            isSimulated = obj.optBoolean("isSimulated", false),
            lastError = obj.optNullableString("lastError"),
            traceCount = obj.optInt("traceCount", 0),
            updatedAtEpochMs = obj.optLong("updatedAtEpochMs", 0L),
        )
    }

    fun parseDiscoveryResult(jsonText: String): CameraDiscoveryResult {
        val obj = JSONObject(jsonText)
        val ok = obj.optBoolean("ok", false)
        val ident = obj.optJSONObject("identity")
        val raw = obj.optJSONObject("rawValidation")
        return CameraDiscoveryResult(
            ok = ok,
            endpoint = obj.optNullableString("endpoint"),
            modelName = ident?.optNullableString("model_name"),
            friendlyName = ident?.optNullableString("friendly_name"),
            applicationName = ident?.optNullableString("application_name"),
            apiVersion = ident?.optNullableString("api_version"),
            udn = ident?.optNullableString("udn") ?: ident?.optNullableString("stable_device_id"),
            descriptorLocation = ident?.optNullableString("descriptor_location"),
            cameraStatus = obj.optNullableString("cameraStatus"),
            readyForCapture = obj.optBoolean("readyForCapture", false),
            storageStatus = obj.optNullableString("storageStatus"),
            criticalIntervention = obj.optNullableString("criticalIntervention"),
            rawValidationStatus = raw?.optNullableString("status"),
            rawValidationDetail = raw?.optNullableString("detail"),
            stillQuality = obj.optNullableString("stillQuality") ?: raw?.optNullableString("current_quality"),
            batteryPercent = if (obj.has("batteryPercent") && !obj.isNull("batteryPercent")) {
                obj.optInt("batteryPercent")
            } else {
                null
            },
            batteryStatus = obj.optNullableString("batteryStatus"),
            snapshotLatencyMs = if (obj.has("snapshotLatencyMs") && !obj.isNull("snapshotLatencyMs")) {
                obj.optDouble("snapshotLatencyMs")
            } else {
                null
            },
            isSimulated = obj.optBoolean("isSimulated", false),
            error = obj.optNullableString("error"),
        )
    }

    private fun safeElapsedRealtimeMs(): Long {
        return try {
            SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            System.nanoTime() / 1_000_000L
        }
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key, "")
        return value.ifEmpty { null }
    }
}
