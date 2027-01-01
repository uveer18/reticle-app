package com.reticle.app.service

import com.reticle.app.bridge.BridgeNetworkHooks
import com.reticle.app.bridge.BridgeSessionHandle
import com.reticle.app.bridge.PythonEngineBridge
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.LeaseOwner
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.UserInterventionDecision
import com.reticle.app.network.CameraConnectionManager
import com.reticle.app.network.ConnectionEventListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Callback hook implemented by [CaptureForegroundService] (or test doubles) to
 * bind Android foreground-service lifecycle, wake-lock scoping, and notifications
 * to [SessionCoordinator].
 */
interface ServiceHostCallbacks {
    fun onEnteringForeground(sessionId: String, config: SessionConfig)
    fun onSessionSnapshot(snapshot: SessionSnapshot)
    fun onAcquireWakeLock(sessionId: String)
    fun onReleaseWakeLock(sessionId: String)
    fun onServiceStopped()
}

/**
 * Pure coordinator implementing Diagram 08 (Foreground Service Lifecycle),
 * Diagram 11 (Capture Session), and Diagram 12 (Recovery Sequence).
 *
 * State machine:
 *   STOPPED -> STARTING -> ACTIVE -> STOPPING -> STOPPED
 *
 * Guarantees:
 * - Owns at most one active capture session; duplicate Start commands are rejected.
 * - Acquires existing camera Wi-Fi lease without disconnecting/reconnecting.
 * - Routes connectivity loss/reacquisition events safely to the Python bridge.
 * - Releases wake lock, network lease, simulator, and worker exactly once on stop.
 */
class SessionCoordinator(
    private val connectionManager: CameraConnectionManager,
    private val pythonBridge: PythonEngineBridge,
    private val diagnosticLog: DiagnosticLog,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val record: (HistoryEntry) -> Unit = {},
) : ConnectionEventListener {

    private val lock = Any()

    private val _serviceState = MutableStateFlow(ForegroundServiceState.STOPPED)
    val serviceState: StateFlow<ForegroundServiceState> = _serviceState.asStateFlow()

    private val _sessionSnapshot = MutableStateFlow(SessionSnapshot())
    val sessionSnapshot: StateFlow<SessionSnapshot> = _sessionSnapshot.asStateFlow()

    private var startEpochMs = 0L
    private var startElapsedMs = 0L
    private var finishedMs: Long? = null

    // Caller holds lock. Freeze on the first terminal snapshot, even if worker cleanup is slow.
    private fun timed(snapshot: SessionSnapshot): SessionSnapshot {
        val time = finishedMs ?: clockMs()
        if (snapshot.isTerminal) finishedMs = time
        return snapshot.copy(startedElapsedMs = startElapsedMs,
            elapsedSeconds = (time - startElapsedMs).coerceAtLeast(0L) / 1000.0)
    }

    private var activeSessionId: String? = null
    private var activeHandle: BridgeSessionHandle? = null
    private var activeConfig: SessionConfig? = null
    private var ownsNetworkLease: Boolean = false
    private var startedSimulatorForSession: Boolean = false
    private var hostCallbacks: ServiceHostCallbacks? = null
    @Volatile
    private var uiInCaptureFlow: Boolean = true

    init {
        connectionManager.setEventListener(this)
    }

    fun attachHost(callbacks: ServiceHostCallbacks?) {
        synchronized(lock) {
            hostCallbacks = callbacks
        }
    }

    fun setUiInCaptureFlow(inFlow: Boolean) {
        uiInCaptureFlow = inFlow
    }

    fun activeSessionId(): String? = synchronized(lock) { activeSessionId }

    /**
     * Clears only the finished UI presentation when no session is active.
     * Preserves configuration and never deletes any journal or starts a shutter.
     */
    fun resetFinishedPresentation(): Boolean {
        synchronized(lock) {
            if (_serviceState.value != ForegroundServiceState.STOPPED) return false
            if (!_sessionSnapshot.value.isTerminal && _sessionSnapshot.value.sessionId.isNotEmpty()) return false
            _sessionSnapshot.value = SessionSnapshot()
            diagnosticLog.info(TAG, "Reset finished session presentation back to ready")
            return true
        }
    }

    /**
     * Releases an idle camera Wi-Fi lease when leaving the pairing/session flow.
     * Never releases while a session is STARTING, ACTIVE, or STOPPING.
     */
    fun releaseIdleLeaseIfPossible(reason: String) {
        synchronized(lock) {
            if (_serviceState.value != ForegroundServiceState.STOPPED) return
        }
        val state = connectionManager.snapshot.value.state
        if (state != ConnectionState.DISCONNECTED) {
            connectionManager.release(reason)
        }
    }

    /**
     * Start a new capture session if and only if the service is [ForegroundServiceState.STOPPED].
     * Duplicate Start commands are safely rejected and return null.
     */
    fun startSession(config: SessionConfig): String? {
        val validationError = config.validate()
        if (validationError != null) {
            diagnosticLog.warn(TAG, "Rejected invalid session config: $validationError")
            _sessionSnapshot.value = _sessionSnapshot.value.copy(lastError = validationError)
            return null
        }

        val sessionId: String
        val host: ServiceHostCallbacks?
        val simulated = config.effectiveSimulator
        var effectiveConfig = config

        synchronized(lock) {
            if (_serviceState.value != ForegroundServiceState.STOPPED) {
                diagnosticLog.warn(
                    TAG,
                    "Rejected duplicate Start command while service state is ${_serviceState.value} (active=$activeSessionId)",
                )
                return null
            }
            sessionId = "S-" + UUID.randomUUID().toString().substring(0, 8)
            _serviceState.value = ForegroundServiceState.STARTING
            activeSessionId = sessionId
            activeConfig = config
            startEpochMs = System.currentTimeMillis()
            startElapsedMs = clockMs()
            finishedMs = null
            _sessionSnapshot.value = SessionSnapshot(sessionId = sessionId, sessionState = "INITIALIZING",
                mode = config.mode, targetFrames = config.targetFrames, isSimulated = simulated,
                startedElapsedMs = startElapsedMs)
            ownsNetworkLease = false
            startedSimulatorForSession = false
            host = hostCallbacks
        }

        diagnosticLog.info(
            TAG,
            "Starting session $sessionId (mode=${config.mode}, count=${config.targetFrames}, sim=$simulated)",
        )

        try {
            host?.onEnteringForeground(sessionId, config)

            if (simulated) {
                if (effectiveConfig.endpointOverride.isNullOrBlank()) {
                    val simEndpoint = pythonBridge.startDebugSimulator()
                        ?: throw IllegalStateException("Debug simulator unavailable in this build")
                    effectiveConfig = effectiveConfig.copy(endpointOverride = simEndpoint)
                    synchronized(lock) {
                        activeConfig = effectiveConfig
                        startedSimulatorForSession = true
                    }
                }
            } else {
                // Transfer already-BOUND pairing lease to the foreground service without reconnecting.
                val transferred = connectionManager.transferLeaseToService()
                if (!transferred) {
                    throw IllegalStateException(
                        "Camera Wi-Fi must be paired and BOUND before starting a hardware capture session " +
                            "(current=${connectionManager.snapshot.value.state})",
                    )
                }
                synchronized(lock) {
                    ownsNetworkLease = true
                }
            }

            // If stop was requested while STARTING, abort cleanly via STARTING -> STOPPING -> STOPPED.
            synchronized(lock) {
                if (_serviceState.value != ForegroundServiceState.STARTING || activeSessionId != sessionId) {
                    completeTeardownLocked(sessionId, reason = "Cancelled during startup")
                    return null
                }
            }

            host?.onAcquireWakeLock(sessionId)

            val networkHooks = object : BridgeNetworkHooks {
                override fun isNetworkBound(): Boolean = simulated || connectionManager.isBound()
                override fun getLocalIpv4(): String? = connectionManager.currentLocalIpv4()
                override fun acquireMulticastLock(): Boolean =
                    if (simulated) true else connectionManager.acquireMulticastLock()

                override fun releaseMulticastLock() {
                    if (!simulated) connectionManager.releaseMulticastLock()
                }

                override fun requestCameraNetworkForRecovery(timeoutSeconds: Double): Boolean {
                    if (simulated) return true
                    val timeoutMs = (timeoutSeconds * 1000.0).toLong().coerceIn(1_000L, 25_000L)
                    return connectionManager.attemptRecoveryReconnectBlocking(timeoutMs)
                }
            }

            val initialBound = simulated || connectionManager.isBound()
            val initialIpv4 = connectionManager.currentLocalIpv4()

            val handle = pythonBridge.startSession(
                sessionId = sessionId,
                config = effectiveConfig,
                initialNetworkBound = initialBound,
                initialLocalIpv4 = initialIpv4,
                networkHooks = networkHooks,
                onSnapshot = { snapshot -> onEngineSnapshot(sessionId, snapshot) },
                onFinished = { finalSnap, error -> onWorkerFinished(sessionId, finalSnap, error) },
            )

            synchronized(lock) {
                if (_serviceState.value != ForegroundServiceState.STARTING || activeSessionId != sessionId) {
                    handle.requestCancel("Cancelled during startup")
                    activeHandle = handle
                    return sessionId
                }
                activeHandle = handle
                _serviceState.value = ForegroundServiceState.ACTIVE
            }

            diagnosticLog.info(TAG, "Session $sessionId is now ACTIVE")
            return sessionId
        } catch (t: Throwable) {
            diagnosticLog.error(TAG, "Session $sessionId failed in STARTING: ${t.message}")
            synchronized(lock) {
                if (activeSessionId != sessionId) return null
                _sessionSnapshot.value = timed(_sessionSnapshot.value.copy(sessionState = "TERMINATED",
                    lastError = t.message ?: "Failed to start capture session"))
            }
            beginTeardown(sessionId, reason = t.message ?: "Startup failure", cancelWorker = false)
            return null
        }
    }

    /**
     * Safe, session-scoped, idempotent stop request.
     * Ignores stale commands targeting a previous or unknown session ID.
     */
    fun stopSession(sessionId: String?, reason: String = "Stopped by user"): Boolean {
        val handle: BridgeSessionHandle?
        val matchedId: String
        synchronized(lock) {
            val currentId = activeSessionId ?: return false
            if (sessionId != null && sessionId != currentId) {
                diagnosticLog.info(TAG, "Ignored stale stop command for $sessionId (active=$currentId)")
                return false
            }
            if (_serviceState.value == ForegroundServiceState.STOPPED) {
                return false
            }
            matchedId = currentId
            handle = activeHandle
            if (_serviceState.value == ForegroundServiceState.STARTING || _serviceState.value == ForegroundServiceState.ACTIVE) {
                _serviceState.value = ForegroundServiceState.STOPPING
            }
        }

        diagnosticLog.info(TAG, "Stopping session $matchedId ($reason)")
        if (handle != null) {
            handle.requestCancel(reason)
        } else {
            beginTeardown(matchedId, reason = reason, cancelWorker = false)
        }
        return true
    }

    fun submitImmediate(sessionId: String?): Boolean {
        val handle = synchronized(lock) {
            val currentId = activeSessionId ?: return false
            if (sessionId != null && sessionId != currentId) return false
            if (_serviceState.value != ForegroundServiceState.ACTIVE) return false
            activeHandle
        } ?: return false
        return handle.submitImmediate()
    }

    /**
     * Deliver an explicit user decision (RECONNECT or TERMINATE) during SUSPENDED / AWAITING_USER.
     * Session-scoped and idempotent against repeated notification taps.
     */
    fun submitUserDecision(sessionId: String?, decision: UserInterventionDecision): Boolean {
        val handle = synchronized(lock) {
            val currentId = activeSessionId ?: return false
            if (sessionId != null && sessionId != currentId) {
                diagnosticLog.info(TAG, "Ignored stale decision $decision for $sessionId (active=$currentId)")
                return false
            }
            if (_serviceState.value != ForegroundServiceState.ACTIVE) return false
            activeHandle
        } ?: return false

        diagnosticLog.info(TAG, "Delivering user decision $decision for session ${handle.sessionId}")
        if (decision == UserInterventionDecision.TERMINATE) {
            synchronized(lock) {
                if (_serviceState.value == ForegroundServiceState.ACTIVE) {
                    _serviceState.value = ForegroundServiceState.STOPPING
                }
            }
        }
        return handle.submitUserDecision(decision)
    }

    // ---- ConnectionEventListener (never mutates engine state illegally)

    override fun onNetworkBound(generation: Long, localIpv4: String?) {
        val handle = synchronized(lock) { activeHandle } ?: return
        handle.notifyNetworkBound(generation, localIpv4)
    }

    override fun onNetworkLost(generation: Long) {
        val handle = synchronized(lock) { activeHandle } ?: return
        diagnosticLog.warn(TAG, "Forwarding camera Wi-Fi loss (gen=$generation) to session ${handle.sessionId}")
        handle.notifyNetworkLost(generation)
    }

    // ---- Worker callbacks

    private fun onEngineSnapshot(sessionId: String, incoming: SessionSnapshot) {
        val host: ServiceHostCallbacks?
        val previous: SessionSnapshot
        val snapshot: SessionSnapshot
        synchronized(lock) {
            if (activeSessionId != sessionId || finishedMs != null) return
            previous = _sessionSnapshot.value
            snapshot = timed(incoming.copy(sessionId = sessionId))
            _sessionSnapshot.value = snapshot
            host = hostCallbacks
        }
        if (snapshot.finalizedFrames != previous.finalizedFrames ||
            snapshot.sessionState != previous.sessionState ||
            snapshot.recoveryState != previous.recoveryState
        ) {
            diagnosticLog.info(
                TAG,
                "Snapshot[$sessionId] state=${snapshot.sessionState} eng=${snapshot.engineState} " +
                    "rec=${snapshot.recoveryState}(ep=${snapshot.recoveryEpisodes},att=${snapshot.recoveryAttempts}) " +
                    "frames=${snapshot.finalizedFrames}/${snapshot.targetFrames} " +
                    "(ACK=${snapshot.acknowledged},FAIL=${snapshot.failed},AMB=${snapshot.ambiguous}) " +
                    "elapsed=${snapshot.elapsedSeconds}s sim=${snapshot.isSimulated}",
            )
        }
        snapshot.summary?.let { s ->
            diagnosticLog.info(
                TAG,
                "Summary[$sessionId] final=${s.finalState} frames=${s.finalizedFrames}/${s.targetFrames} " +
                    "ACK=${s.acknowledged} FAIL=${s.failed} AMB=${s.ambiguous} retries=${s.retries} " +
                    "apiTotal=${s.totalApiRequests} apiMaxFrame=${s.maxApiRequestsPerFrame} " +
                    "rec=${s.successfulRecoveries}/${s.recoveryEpisodes}(att=${s.recoveryAttempts},int=${s.userInterventions}) " +
                    "missed=${s.missedSlots} late=${s.lateDispatches} rebased=${s.rebasedCount} " +
                    "elapsed=${s.elapsedSeconds}s raw=${s.rawValidationStatus} reason=${s.terminationReason}",
            )
        }
        host?.onSessionSnapshot(snapshot)
    }

    private fun onWorkerFinished(sessionId: String, finalSnapshot: SessionSnapshot?, error: Throwable?) {
        val resolvedSnapshot: SessionSnapshot
        val host = synchronized(lock) {
            if (activeSessionId != sessionId) return
            val last = finalSnapshot ?: _sessionSnapshot.value
            resolvedSnapshot = timed(last.copy(sessionId = sessionId,
                sessionState = if (last.isTerminal) last.sessionState else "TERMINATED",
                lastError = error?.message ?: last.lastError))
            _sessionSnapshot.value = resolvedSnapshot
            hostCallbacks
        }
        host?.onSessionSnapshot(resolvedSnapshot)

        beginTeardown(
            sessionId = sessionId,
            reason = resolvedSnapshot.summary?.terminationReason ?: error?.message ?: resolvedSnapshot.sessionState,
            cancelWorker = false,
        )
    }

    private fun beginTeardown(sessionId: String, reason: String, cancelWorker: Boolean) {
        val entry: HistoryEntry
        val handleToCancel: BridgeSessionHandle?
        val releaseLease: Boolean
        val stopSim: Boolean
        val host: ServiceHostCallbacks?

        synchronized(lock) {
            if (activeSessionId != sessionId) return
            if (_serviceState.value == ForegroundServiceState.STOPPED) return
            _serviceState.value = ForegroundServiceState.STOPPING
            handleToCancel = if (cancelWorker) activeHandle else null
            releaseLease = ownsNetworkLease
            ownsNetworkLease = false
            stopSim = startedSimulatorForSession
            startedSimulatorForSession = false
            val config = activeConfig ?: return
            val last = _sessionSnapshot.value
            if (!last.isTerminal) _sessionSnapshot.value = timed(last.copy(sessionState = "TERMINATED"))
            entry = HistoryEntry(startEpochMs, config, _sessionSnapshot.value)
            activeHandle = null
            activeConfig = null
            host = hostCallbacks
        }

        handleToCancel?.requestCancel(reason)
        if (stopSim) {
            pythonBridge.stopDebugSimulator()
        }
        if (releaseLease && connectionManager.snapshot.value.owner == LeaseOwner.SERVICE) {
            if (uiInCaptureFlow) {
                // Preserve healthy BOUND Wi-Fi lease for user-initiated follow-up sessions on-route;
                // automatically release if network was LOST (e.g. recovery terminated).
                connectionManager.returnLeaseToPairingOrRelease("session $sessionId ended: $reason")
            } else {
                // Stopped off-route: release through current ConnectionManager.
                connectionManager.release("session $sessionId ended off-route: $reason")
            }
        }
        host?.onReleaseWakeLock(sessionId)

        synchronized(lock) {
            if (activeSessionId == sessionId) {
                activeSessionId = null
                _serviceState.value = ForegroundServiceState.STOPPED
            }
        }
        diagnosticLog.info(TAG, "Session $sessionId teardown complete -> STOPPED ($reason)")
        runCatching { record(entry) }.onFailure {
            diagnosticLog.error(TAG, "Could not store session history: ${it.message}")
        }
        host?.onServiceStopped()
    }

    private fun completeTeardownLocked(sessionId: String, reason: String) {
        _serviceState.value = ForegroundServiceState.STOPPED
        activeSessionId = null
        activeHandle = null
        activeConfig = null
        ownsNetworkLease = false
        startedSimulatorForSession = false
        diagnosticLog.info(TAG, "Session $sessionId aborted before ACTIVE ($reason)")
    }

    /**
     * Called when the Android Service is destroyed externally (e.g., OS teardown).
     */
    fun onHostDestroyed() {
        val currentId = synchronized(lock) { activeSessionId } ?: return
        stopSession(currentId, "Service destroyed")
    }

    companion object {
        private const val TAG = "SessionCoord"
    }
}
