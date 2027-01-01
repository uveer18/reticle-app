package com.reticle.app.model

import com.reticle.app.BuildConfig

enum class CaptureMode {
    INTERVAL,
    IMMEDIATE,
}

enum class ForegroundServiceState {
    STOPPED,
    STARTING,
    ACTIVE,
    STOPPING,
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    BOUND,
    LOST,
    RELEASING,
}

enum class LeaseOwner {
    NONE,
    PAIRING,
    SERVICE,
}

enum class PairingSource {
    MANUAL,
    QR,
    NFC,
}

enum class UserInterventionDecision {
    RECONNECT,
    TERMINATE,
}

/**
 * Validated camera Wi-Fi credentials.
 *
 * Security requirement (Section 6): never log passwords, credential-bearing QR
 * payloads, or NFC credential data. [toString] redacts [password].
 */
data class PairingCredentials(
    val ssid: String,
    val password: String,
    val source: PairingSource,
    val modelHint: String? = null,
    val hardwareVerifiedFormat: Boolean = false,
) {
    override fun toString(): String =
        "PairingCredentials(ssid='$ssid', password='[REDACTED]', source=$source, modelHint=$modelHint)"
}

data class ConnectionSnapshot(
    val state: ConnectionState = ConnectionState.DISCONNECTED,
    val generation: Long = 0L,
    val owner: LeaseOwner = LeaseOwner.NONE,
    val ssid: String? = null,
    val localIpv4: String? = null,
    val lastError: String? = null,
    val awaitingUserApproval: Boolean = false,
)

data class CameraDiscoveryResult(
    val ok: Boolean,
    val endpoint: String? = null,
    val modelName: String? = null,
    val friendlyName: String? = null,
    val applicationName: String? = null,
    val apiVersion: String? = null,
    val udn: String? = null,
    val descriptorLocation: String? = null,
    val cameraStatus: String? = null,
    val readyForCapture: Boolean = false,
    val storageStatus: String? = null,
    val criticalIntervention: String? = null,
    val rawValidationStatus: String? = null,
    val rawValidationDetail: String? = null,
    val stillQuality: String? = null,
    val batteryPercent: Int? = null,
    val batteryStatus: String? = null,
    val snapshotLatencyMs: Double? = null,
    val isSimulated: Boolean = false,
    val error: String? = null,
)

data class SessionConfig(
    val mode: CaptureMode = CaptureMode.INTERVAL,
    val targetFrames: Int = 5,
    val intervalSeconds: Double? = 5.0,
    val requireRaw: Boolean = true,
    val enforceRaw: Boolean = true,
    val rawConfirmedOnCamera: Boolean = false,
    val autoRefillImmediate: Boolean = true,
    val endpointOverride: String? = null,
    val useDebugSimulator: Boolean = false,
) {
    val effectiveSimulator: Boolean
        get() = useDebugSimulator && BuildConfig.ENABLE_DEBUG_SIMULATOR

    fun validate(): String? {
        if (targetFrames !in 1..MAX_SESSION_FRAMES) {
            return "Target frames must be between 1 and $MAX_SESSION_FRAMES"
        }
        if (mode == CaptureMode.INTERVAL && (intervalSeconds == null || intervalSeconds <= 0.0)) {
            return "Interval mode requires an interval > 0 seconds"
        }
        return null
    }

    companion object {
        const val MAX_SESSION_FRAMES = 9999
    }
}

data class CameraIdentitySnapshot(
    val endpoint: String,
    val applicationName: String?,
    val apiVersion: String?,
    val modelName: String?,
    val friendlyName: String?,
    val udn: String?,
    val serialNumber: String?,
    val stableDeviceId: String?,
)

data class InterventionSnapshot(
    val sequence: Int,
    val phase: String,
    val reason: String,
    val critical: Boolean,
    val finalizedFrames: Int,
    val targetFrames: Int,
    val activeFrameId: String?,
)

data class SessionSummarySnapshot(
    val finalState: String,
    val mode: String,
    val targetFrames: Int,
    val finalizedFrames: Int,
    val acknowledged: Int,
    val failed: Int,
    val ambiguous: Int,
    val retries: Int,
    val totalApiRequests: Int,
    val maxApiRequestsPerFrame: Int,
    val postAckReadinessFaults: Int,
    val recoveryEpisodes: Int,
    val recoveryAttempts: Int,
    val successfulRecoveries: Int,
    val userInterventions: Int,
    val missedSlots: Int,
    val lateDispatches: Int,
    val rebasedCount: Int,
    val elapsedSeconds: Double,
    val terminationReason: String?,
    val isSimulated: Boolean,
    val rawValidationStatus: String?,
)

/**
 * Immutable snapshot projected from the authoritative Python capture engine.
 *
 * Logical progress is strictly defined as:
 *   finalizedFrames = acknowledged + failed + ambiguous
 */
data class SessionSnapshot(
    val sessionId: String = "",
    val sessionState: String = "IDLE",
    val engineState: String = "UNKNOWN",
    val schedulerState: String = "INACTIVE",
    val recoveryState: String = "INACTIVE",
    val mode: CaptureMode = CaptureMode.INTERVAL,
    val intervalSeconds: Double? = null,
    val nextSlotDeadlineElapsedMs: Long? = null,
    val targetFrames: Int = 0,
    val finalizedFrames: Int = 0,
    val acknowledged: Int = 0,
    val failed: Int = 0,
    val ambiguous: Int = 0,
    val currentFrameId: String? = null,
    val activeEndpoint: String? = null,
    val cameraIdentity: CameraIdentitySnapshot? = null,
    val rawValidationStatus: String? = null,
    val rawValidationDetail: String? = null,
    val recoveryEpisodes: Int = 0,
    val recoveryAttempts: Int = 0,
    val currentRecoveryAttempt: Int = 0,
    val intervention: InterventionSnapshot? = null,
    val summary: SessionSummarySnapshot? = null,
    val elapsedSeconds: Double = 0.0,
    val estimatedRemainingSeconds: Double? = null,
    val isSimulated: Boolean = false,
    val lastError: String? = null,
    val traceCount: Int = 0,
    val startedElapsedMs: Long? = null,
    val updatedAtEpochMs: Long = 0L,
) {
    val isTerminal: Boolean
        get() = sessionState == "COMPLETED" || sessionState == "TERMINATED"

    val isRecovering: Boolean
        get() = recoveryState == "RECOVERING"

    val isAwaitingUser: Boolean
        get() = sessionState == "SUSPENDED" || recoveryState == "AWAITING_USER" || intervention != null
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class AccentMode {
    DEFAULT,
    MATERIAL_YOU,
    CUSTOM,
}

data class AppearancePreferences(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accentMode: AccentMode = AccentMode.DEFAULT,
    val customAccentArgb: Int = DEFAULT_ACCENT_ARGB,
    val motionEnabled: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val keepDetailsExpanded: Boolean = false,
    val autoQueue: Boolean = true,
) {
    companion object {
        const val DEFAULT_ACCENT_ARGB: Int = 0xFFED2024.toInt()
    }
}

/**
 * Read-only UI projection for an interrupted Phase 3B journal session.
 *
 * Phase 3B durable journal is not yet integrated in this checkout; this projection
 * carries no persistence logic and is populated only by fixtures or a future 3B owner.
 */
data class InterruptedSessionProjection(
    val sessionId: String,
    val expectedUdn: String?,
    val cameraLabel: String = "α7 II",
    val targetFrames: Int,
    val acknowledged: Int,
    val failed: Int,
    val ambiguous: Int,
    val mode: CaptureMode = CaptureMode.INTERVAL,
    val intervalSeconds: Double? = 5.0,
) {
    val finalized: Int
        get() = (acknowledged + failed + ambiguous).coerceAtMost(targetFrames)

    val remaining: Int
        get() = (targetFrames - finalized).coerceAtLeast(0)
}

data class ResumeChecksProjection(
    val sameCameraVerified: Boolean,
    val cameraReady: Boolean,
    val rawConfirmed: Boolean,
    val cameraMenuLabel: String = "α7 II",
) {
    val canContinue: Boolean
        get() = sameCameraVerified && cameraReady && rawConfirmed
}

data class NotificationDeliveryStatus(
    val notificationsPermitted: Boolean = false,
    val android16LiveUpdatesSupported: Boolean = false,
    val promotedNotificationsPermitted: Boolean = false,
    val lastNotificationPromotable: Boolean = false,
    val lastNotificationDelivered: Boolean = false,
    val lastDeliveryNote: String = "Not posted yet",
)

data class RuntimeDiagnostics(
    val coldStartElapsedMs: Long = 0L,
    val pythonInitMs: Long? = null,
    val engineVersion: String? = null,
    val pythonVersion: String? = null,
    val requestsVersion: String? = null,
    val bridgeSnapshotCount: Long = 0L,
    val lastBridgeParseMicros: Long = 0L,
    val javaHeapUsedMb: Double = 0.0,
    val nativePssMb: Double = 0.0,
)
