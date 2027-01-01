package com.reticle.app.bridge

import android.content.Context
import android.os.SystemClock
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.reticle.app.BuildConfig
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.diagnostics.MemoryMetricsSampler
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.UserInterventionDecision
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Callbacks invoked synchronously from Python on the dedicated worker thread
 * for scoped multicast locking and recovery-authorized Wi-Fi reacquisition.
 */
interface BridgeNetworkHooks {
    fun isNetworkBound(): Boolean
    fun getLocalIpv4(): String?
    fun acquireMulticastLock(): Boolean
    fun releaseMulticastLock()
    fun requestCameraNetworkForRecovery(timeoutSeconds: Double): Boolean
}

/**
 * Listener invoked by Python when a meaningful state/progress change occurs.
 */
interface BridgeSnapshotCallback {
    fun onSnapshotJson(jsonText: String)
}

/**
 * Thread-safe handle to a single live Python capture session.
 */
interface BridgeSessionHandle {
    val sessionId: String
    fun requestCancel(reason: String)
    fun submitImmediate(): Boolean
    fun submitUserDecision(decision: UserInterventionDecision): Boolean
    fun notifyNetworkLost(generation: Long)
    fun notifyNetworkBound(generation: Long, localIpv4: String?)
    fun awaitTermination(timeoutMs: Long): Boolean
}

data class ShootingControl(val key: String, val title: String, val value: String, val options: List<String>)
data class ShootingControls(
    val rows: List<ShootingControl> = emptyList(),
    val stillQuality: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

data class CameraQuickStatus(
    val batteryPercent: Int? = null,
    val batteryStatus: String? = null,
    val stillQuality: String? = null,
)

interface PythonEngineBridge {
    fun cameraControls(camera: CameraDiscoveryResult, localIpv4: String?, key: String?, selection: String?,
        current: java.util.concurrent.Callable<Boolean>): ShootingControls =
        ShootingControls(error = "Camera controls unavailable.")

    fun refreshCameraStatus(camera: CameraDiscoveryResult, localIpv4: String?): CameraQuickStatus? = null

    fun initializeRuntime(): RuntimeDiagnostics
    fun discoverAndVerify(
        localIpv4: String?,
        endpointOverride: String?,
        isSimulated: Boolean,
        networkHooks: BridgeNetworkHooks,
    ): CameraDiscoveryResult

    fun startSession(
        sessionId: String,
        config: SessionConfig,
        initialNetworkBound: Boolean,
        initialLocalIpv4: String?,
        networkHooks: BridgeNetworkHooks,
        onSnapshot: (SessionSnapshot) -> Unit,
        onFinished: (SessionSnapshot?, Throwable?) -> Unit,
    ): BridgeSessionHandle

    fun startDebugSimulator(exposureDelaySeconds: Double = 0.25, longExposure40403Count: Int = 0): String?
    fun stopDebugSimulator()
    fun currentDiagnostics(): RuntimeDiagnostics
}

/**
 * Production Chaquopy bridge connecting Android Kotlin to the pinned Python
 * Reticle engine without duplicating capture state-machine logic.
 */
class ChaquopyEngineBridge(
    private val appContext: Context,
    private val diagnosticLog: DiagnosticLog,
) : PythonEngineBridge {

    private val initLock = Any()
    private val snapshotCount = AtomicLong(0L)
    private val lastParseMicros = AtomicLong(0L)
    private var cachedDiagnostics = RuntimeDiagnostics()

    override fun initializeRuntime(): RuntimeDiagnostics {
        synchronized(initLock) {
            if (cachedDiagnostics.pythonInitMs != null) {
                return currentDiagnostics()
            }
            val startNs = System.nanoTime()
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(appContext))
            }
            val py = Python.getInstance()
            val bridgeMod = py.getModule(BRIDGE_MODULE)
            val infoJson = bridgeMod.callAttr("runtime_info_json").toString()
            val initMs = (System.nanoTime() - startNs) / 1_000_000L
            val info = JSONObject(infoJson)
            cachedDiagnostics = RuntimeDiagnostics(
                coldStartElapsedMs = SystemClock.elapsedRealtime() - MemoryMetricsSampler.processStartElapsedRealtimeMs,
                pythonInitMs = initMs,
                engineVersion = info.optString("engineVersion"),
                pythonVersion = info.optString("pythonVersion"),
                requestsVersion = info.optString("requestsVersion"),
                javaHeapUsedMb = MemoryMetricsSampler.sampleJavaHeapMb(),
                nativePssMb = MemoryMetricsSampler.sampleTotalPssMb(),
            )
            diagnosticLog.info(
                TAG,
                "Python runtime ready in ${initMs}ms (Python ${cachedDiagnostics.pythonVersion}, " +
                    "Reticle ${cachedDiagnostics.engineVersion}, requests ${cachedDiagnostics.requestsVersion})",
            )
            return currentDiagnostics()
        }
    }

    override fun currentDiagnostics(): RuntimeDiagnostics {
        return cachedDiagnostics.copy(
            bridgeSnapshotCount = snapshotCount.get(),
            lastBridgeParseMicros = lastParseMicros.get(),
            javaHeapUsedMb = MemoryMetricsSampler.sampleJavaHeapMb(),
            nativePssMb = MemoryMetricsSampler.sampleTotalPssMb(),
        )
    }

    override fun discoverAndVerify(
        localIpv4: String?,
        endpointOverride: String?,
        isSimulated: Boolean,
        networkHooks: BridgeNetworkHooks,
    ): CameraDiscoveryResult {
        initializeRuntime()
        val bridgeMod = Python.getInstance().getModule(BRIDGE_MODULE)
        val rawJson = bridgeMod.callAttr(
            "discover_and_verify_json",
            localIpv4,
            endpointOverride,
            networkHooks,
            isSimulated,
        ).toString()
        return SnapshotParser.parseDiscoveryResult(rawJson)
    }

    override fun cameraControls(
        camera: CameraDiscoveryResult,
        localIpv4: String?,
        key: String?,
        selection: String?,
        current: java.util.concurrent.Callable<Boolean>,
    ): ShootingControls {
        initializeRuntime()
        val json = JSONObject(Python.getInstance().getModule("reticle_android.camera_settings")
            .callAttr("controls_json", camera.endpoint, localIpv4, camera.isSimulated, camera.udn,
                current, key, selection, camera.descriptorLocation).toString())
        val rows = json.optJSONArray("controls")
        val controls = List(rows?.length() ?: 0) { i ->
            val row = requireNotNull(rows).getJSONObject(i)
            val values = row.getJSONArray("options")
            ShootingControl(row.getString("key"), row.getString("title"), row.getString("value"),
                List(values.length()) { values.getString(it) })
        }
        val quality = if (json.has("stillQuality") && !json.isNull("stillQuality")) {
            json.optString("stillQuality").ifBlank { null }
        } else {
            null
        }
        return ShootingControls(
            rows = controls,
            stillQuality = quality,
            error = if (json.isNull("error")) null else json.getString("error"),
        )
    }

    override fun refreshCameraStatus(camera: CameraDiscoveryResult, localIpv4: String?): CameraQuickStatus? {
        val ep = camera.endpoint ?: return null
        initializeRuntime()
        return try {
            val raw = Python.getInstance().getModule(BRIDGE_MODULE)
                .callAttr("refresh_battery_json", ep, localIpv4, camera.isSimulated).toString()
            val obj = JSONObject(raw)
            if (!obj.optBoolean("ok", false)) return null
            CameraQuickStatus(
                batteryPercent = if (obj.has("batteryPercent") && !obj.isNull("batteryPercent")) {
                    obj.optInt("batteryPercent")
                } else {
                    null
                },
                batteryStatus = if (obj.has("batteryStatus") && !obj.isNull("batteryStatus")) {
                    obj.optString("batteryStatus").ifBlank { null }
                } else {
                    null
                },
                stillQuality = if (obj.has("stillQuality") && !obj.isNull("stillQuality")) {
                    obj.optString("stillQuality").ifBlank { null }
                } else {
                    null
                },
            )
        } catch (_: Throwable) {
            null
        }
    }

    override fun startSession(
        sessionId: String,
        config: SessionConfig,
        initialNetworkBound: Boolean,
        initialLocalIpv4: String?,
        networkHooks: BridgeNetworkHooks,
        onSnapshot: (SessionSnapshot) -> Unit,
        onFinished: (SessionSnapshot?, Throwable?) -> Unit,
    ): BridgeSessionHandle {
        initializeRuntime()
        val configJson = SnapshotParser.encodeSessionConfig(config)
        val controllerRef = AtomicReference<PyObject?>(null)
        val terminated = AtomicBoolean(false)
        val pendingCancelReason = AtomicReference<String?>(null)
        val pendingNetworkLossGen = AtomicReference<Long?>(null)

        val callback = object : BridgeSnapshotCallback {
            override fun onSnapshotJson(jsonText: String) {
                val t0 = System.nanoTime()
                val snapshot = SnapshotParser.parseSessionSnapshot(jsonText)
                lastParseMicros.set((System.nanoTime() - t0) / 1_000L)
                snapshotCount.incrementAndGet()
                onSnapshot(snapshot)
            }
        }

        val worker = Thread(
            {
                var finalSnapshot: SessionSnapshot? = null
                var failure: Throwable? = null
                try {
                    val bridgeMod = Python.getInstance().getModule(BRIDGE_MODULE)
                    val controller = bridgeMod.callAttr(
                        "create_session_controller",
                        sessionId,
                        configJson,
                        networkHooks,
                        callback,
                        initialNetworkBound,
                        initialLocalIpv4,
                    )
                    controllerRef.set(controller)

                    // Deliver any early cancel or network-loss signal that arrived during startup.
                    pendingNetworkLossGen.getAndSet(null)?.let { gen ->
                        controller.callAttr("notify_network_lost", gen)
                    }
                    pendingCancelReason.getAndSet(null)?.let { reason ->
                        controller.callAttr("request_cancel", reason)
                    }

                    val finalJson = controller.callAttr("run_blocking").toString()
                    finalSnapshot = SnapshotParser.parseSessionSnapshot(finalJson)
                } catch (t: Throwable) {
                    failure = t
                    diagnosticLog.error(TAG, "Python worker failed for session $sessionId: ${t.message}")
                } finally {
                    // Release Python object reference promptly to prevent GC retention across sessions.
                    controllerRef.set(null)
                    terminated.set(true)
                    onFinished(finalSnapshot, failure)
                }
            },
            "reticle-py-worker-$sessionId",
        ).apply {
            isDaemon = false
        }

        worker.start()

        return object : BridgeSessionHandle {
            override val sessionId: String = sessionId

            override fun requestCancel(reason: String) {
                val ctrl = controllerRef.get()
                if (ctrl != null) {
                    try {
                        ctrl.callAttr("request_cancel", reason)
                    } catch (_: Throwable) {
                    }
                } else {
                    pendingCancelReason.set(reason)
                }
            }

            override fun submitImmediate(): Boolean {
                val ctrl = controllerRef.get() ?: return false
                return try {
                    ctrl.callAttr("submit_immediate").toBoolean()
                } catch (_: Throwable) {
                    false
                }
            }

            override fun submitUserDecision(decision: UserInterventionDecision): Boolean {
                val ctrl = controllerRef.get() ?: return false
                return try {
                    ctrl.callAttr("submit_user_decision", decision.name).toBoolean()
                } catch (_: Throwable) {
                    false
                }
            }

            override fun notifyNetworkLost(generation: Long) {
                val ctrl = controllerRef.get()
                if (ctrl != null) {
                    try {
                        ctrl.callAttr("notify_network_lost", generation)
                    } catch (_: Throwable) {
                    }
                } else {
                    pendingNetworkLossGen.set(generation)
                }
            }

            override fun notifyNetworkBound(generation: Long, localIpv4: String?) {
                val ctrl = controllerRef.get() ?: return
                try {
                    ctrl.callAttr("notify_network_bound", generation, localIpv4)
                } catch (_: Throwable) {
                }
            }

            override fun awaitTermination(timeoutMs: Long): Boolean {
                if (terminated.get()) return true
                return try {
                    worker.join(timeoutMs)
                    terminated.get()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    terminated.get()
                }
            }
        }
    }

    override fun startDebugSimulator(exposureDelaySeconds: Double, longExposure40403Count: Int): String? {
        if (!BuildConfig.ENABLE_DEBUG_SIMULATOR) return null
        initializeRuntime()
        return try {
            val simMod = Python.getInstance().getModule(DEBUG_SIM_MODULE)
            val endpoint = simMod.callAttr("start_debug_simulator", exposureDelaySeconds, longExposure40403Count).toString()
            diagnosticLog.info(TAG, "Started DEBUG-ONLY local Sony HTTP simulator at $endpoint")
            endpoint
        } catch (t: Throwable) {
            diagnosticLog.error(TAG, "Failed to start debug simulator: ${t.message}")
            null
        }
    }

    override fun stopDebugSimulator() {
        if (!BuildConfig.ENABLE_DEBUG_SIMULATOR || !Python.isStarted()) return
        try {
            val simMod = Python.getInstance().getModule(DEBUG_SIM_MODULE)
            simMod.callAttr("stop_debug_simulator")
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val TAG = "PythonBridge"
        private const val BRIDGE_MODULE = "reticle_android.bridge"
        private const val DEBUG_SIM_MODULE = "reticle_android.sim_camera"
    }
}
