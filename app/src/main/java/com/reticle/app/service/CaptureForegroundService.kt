package com.reticle.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.reticle.app.ReticleApplication
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.UserInterventionDecision
import com.reticle.app.notification.SessionNotificationController
import kotlinx.coroutines.flow.StateFlow

/**
 * Started + bound Android Foreground Service (type `connectedDevice`) owning
 * exactly one active Reticle capture session (Diagram 08, Section 8).
 *
 * Key lifecycle invariants:
 * - Returns [START_NOT_STICKY]: never automatically restarts an interrupted
 *   capture session after process death (Phase 3B handles durable inspection).
 * - Activity recreation, backgrounding, or screen-off does not destroy the
 *   service or spawn another Python worker.
 * - Scoped partial wake lock acquired only while ACTIVE and released exactly once.
 */
class CaptureForegroundService : Service(), ServiceHostCallbacks {

    inner class LocalBinder : Binder() {
        val serviceState: StateFlow<ForegroundServiceState>
            get() = coordinator.serviceState
        val sessionSnapshot: StateFlow<SessionSnapshot>
            get() = coordinator.sessionSnapshot
    }

    private val binder = LocalBinder()
    private val wakeLockGuard = Any()
    private var partialWakeLock: PowerManager.WakeLock? = null

    private lateinit var coordinator: SessionCoordinator
    private lateinit var notificationController: SessionNotificationController
    private lateinit var diagnosticLog: DiagnosticLog

    override fun onCreate() {
        super.onCreate()
        val app = application as ReticleApplication
        coordinator = app.sessionCoordinator
        notificationController = app.notificationController
        diagnosticLog = app.diagnosticLog
        coordinator.attachHost(this)
        diagnosticLog.info(TAG, "CaptureForegroundService created")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_SESSION -> {
                val config = extractConfig(intent)
                val startedId = coordinator.startSession(config)
                if (startedId == null && coordinator.serviceState.value == ForegroundServiceState.STOPPED) {
                    stopSelf()
                }
            }

            ACTION_STOP_SESSION -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
                coordinator.stopSession(sessionId, "Stopped from notification/UI")
            }

            ACTION_USER_TERMINATE -> {
                val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
                coordinator.submitUserDecision(sessionId, UserInterventionDecision.TERMINATE)
            }

            else -> {
                if (coordinator.serviceState.value == ForegroundServiceState.STOPPED) {
                    stopSelf()
                }
            }
        }
        // Section 8: never automatically restart an interrupted session after process death.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        diagnosticLog.info(TAG, "CaptureForegroundService destroying")
        coordinator.onHostDestroyed()
        coordinator.attachHost(null)
        releaseWakeLockInternal("onDestroy")
        super.onDestroy()
    }

    // ---- ServiceHostCallbacks

    override fun onEnteringForeground(sessionId: String, config: SessionConfig) {
        val notification = notificationController.buildInitialOngoingNotification(
            sessionId = sessionId,
            targetFrames = config.targetFrames,
            isSimulated = config.effectiveSimulator,
        )
        ServiceCompat.startForeground(
            this,
            SessionNotificationController.ONGOING_NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
    }

    override fun onSessionSnapshot(snapshot: SessionSnapshot) {
        notificationController.handleSnapshot(snapshot)
    }

    override fun onAcquireWakeLock(sessionId: String) {
        synchronized(wakeLockGuard) {
            if (partialWakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Reticle:CaptureSession").apply {
                setReferenceCounted(false)
                // Hard safety ceiling (12 hours); always released earlier on normal stop/completion.
                acquire(MAX_WAKE_LOCK_MS)
            }
            partialWakeLock = wl
            diagnosticLog.info(TAG, "Acquired scoped PARTIAL_WAKE_LOCK for session $sessionId")
        }
    }

    override fun onReleaseWakeLock(sessionId: String) {
        releaseWakeLockInternal("session $sessionId end")
    }

    override fun onServiceStopped() {
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    private fun releaseWakeLockInternal(reason: String) {
        synchronized(wakeLockGuard) {
            val wl = partialWakeLock
            partialWakeLock = null
            if (wl != null && wl.isHeld) {
                try {
                    wl.release()
                    diagnosticLog.info(TAG, "Released PARTIAL_WAKE_LOCK ($reason)")
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun extractConfig(intent: Intent): SessionConfig {
        val mode = when (intent.getStringExtra(EXTRA_MODE)) {
            CaptureMode.IMMEDIATE.name -> CaptureMode.IMMEDIATE
            else -> CaptureMode.INTERVAL
        }
        val hasInterval = intent.hasExtra(EXTRA_INTERVAL_S)
        val interval = if (hasInterval) intent.getDoubleExtra(EXTRA_INTERVAL_S, 5.0) else null
        return SessionConfig(
            mode = mode,
            targetFrames = intent.getIntExtra(EXTRA_TARGET_FRAMES, 1),
            intervalSeconds = interval,
            requireRaw = intent.getBooleanExtra(EXTRA_REQUIRE_RAW, true),
            enforceRaw = intent.getBooleanExtra(EXTRA_ENFORCE_RAW, true),
            rawConfirmedOnCamera = intent.getBooleanExtra(EXTRA_RAW_CONFIRMED, false),
            autoRefillImmediate = intent.getBooleanExtra(EXTRA_AUTO_REFILL_IMMEDIATE, true),
            endpointOverride = intent.getStringExtra(EXTRA_ENDPOINT_OVERRIDE),
            useDebugSimulator = intent.getBooleanExtra(EXTRA_USE_SIMULATOR, false),
        )
    }

    companion object {
        private const val TAG = "CaptureService"
        private const val MAX_WAKE_LOCK_MS = 12L * 60L * 60L * 1000L

        const val ACTION_START_SESSION = "com.reticle.app.action.START_SESSION"
        const val ACTION_STOP_SESSION = "com.reticle.app.action.STOP_SESSION"
        const val ACTION_USER_TERMINATE = "com.reticle.app.action.USER_TERMINATE"

        const val EXTRA_SESSION_ID = "extra_session_id"
        private const val EXTRA_MODE = "extra_mode"
        private const val EXTRA_TARGET_FRAMES = "extra_target_frames"
        private const val EXTRA_INTERVAL_S = "extra_interval_s"
        private const val EXTRA_REQUIRE_RAW = "extra_require_raw"
        private const val EXTRA_ENFORCE_RAW = "extra_enforce_raw"
        private const val EXTRA_RAW_CONFIRMED = "extra_raw_confirmed"
        private const val EXTRA_AUTO_REFILL_IMMEDIATE = "extra_auto_refill_immediate"
        private const val EXTRA_ENDPOINT_OVERRIDE = "extra_endpoint_override"
        private const val EXTRA_USE_SIMULATOR = "extra_use_simulator"

        fun createStartIntent(context: Context, config: SessionConfig): Intent {
            return Intent(context, CaptureForegroundService::class.java).apply {
                action = ACTION_START_SESSION
                putExtra(EXTRA_MODE, config.mode.name)
                putExtra(EXTRA_TARGET_FRAMES, config.targetFrames)
                if (config.intervalSeconds != null) {
                    putExtra(EXTRA_INTERVAL_S, config.intervalSeconds)
                }
                putExtra(EXTRA_REQUIRE_RAW, config.requireRaw)
                putExtra(EXTRA_ENFORCE_RAW, config.enforceRaw)
                putExtra(EXTRA_RAW_CONFIRMED, config.rawConfirmedOnCamera)
                putExtra(EXTRA_AUTO_REFILL_IMMEDIATE, config.autoRefillImmediate)
                putExtra(EXTRA_ENDPOINT_OVERRIDE, config.endpointOverride)
                putExtra(EXTRA_USE_SIMULATOR, config.useDebugSimulator)
            }
        }

        fun createStopIntent(context: Context, sessionId: String?): Intent {
            return Intent(context, CaptureForegroundService::class.java).apply {
                action = ACTION_STOP_SESSION
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
        }
    }
}
