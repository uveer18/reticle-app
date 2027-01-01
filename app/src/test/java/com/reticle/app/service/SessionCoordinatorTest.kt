package com.reticle.app.service

import com.reticle.app.bridge.BridgeNetworkHooks
import com.reticle.app.bridge.BridgeSessionHandle
import com.reticle.app.bridge.PythonEngineBridge
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.LeaseOwner
import com.reticle.app.model.PairingCredentials
import com.reticle.app.model.PairingSource
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.UserInterventionDecision
import com.reticle.app.network.CameraConnectionManager
import com.reticle.app.network.PlatformNetworkAdapter
import com.reticle.app.network.PlatformNetworkCallback
import com.reticle.app.network.PlatformNetworkHandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionCoordinatorTest {

    private class FakeNetHandle : PlatformNetworkHandle

    private class FakeNetAdapter : PlatformNetworkAdapter {
        var lastCallback: PlatformNetworkCallback? = null
        var unregisterCount = 0
        override fun requestCameraWifi(ssid: String, password: String, timeoutMs: Long, callback: PlatformNetworkCallback): PlatformNetworkHandle {
            lastCallback = callback
            return FakeNetHandle()
        }

        override fun unregisterCallback(handle: PlatformNetworkHandle) { unregisterCount++ }
        override fun bindProcessToNetwork(networkToken: Any?): Boolean = true
        override fun extractLocalIpv4(networkToken: Any): String = "192.168.122.20"
        override fun acquireMulticastLock(): Boolean = true
        override fun releaseMulticastLock() {}
    }

    private class FakeBridge : PythonEngineBridge {
        var startedSessions = 0
        val cancelledReasons = mutableListOf<String>()
        val decisions = mutableListOf<UserInterventionDecision>()
        val networkLostGens = mutableListOf<Long>()
        var onSnapshotFn: ((SessionSnapshot) -> Unit)? = null
        var onFinishedFn: ((SessionSnapshot?, Throwable?) -> Unit)? = null
        var lastSessionId: String = ""

        override fun initializeRuntime(): RuntimeDiagnostics = RuntimeDiagnostics(pythonInitMs = 10L)

        override fun discoverAndVerify(
            localIpv4: String?,
            endpointOverride: String?,
            isSimulated: Boolean,
            networkHooks: BridgeNetworkHooks,
        ): CameraDiscoveryResult = CameraDiscoveryResult(ok = true, endpoint = "http://192.168.122.1:8080/sony/camera")

        override fun startSession(
            sessionId: String,
            config: SessionConfig,
            initialNetworkBound: Boolean,
            initialLocalIpv4: String?,
            networkHooks: BridgeNetworkHooks,
            onSnapshot: (SessionSnapshot) -> Unit,
            onFinished: (SessionSnapshot?, Throwable?) -> Unit,
        ): BridgeSessionHandle {
            startedSessions++
            lastSessionId = sessionId
            onSnapshotFn = onSnapshot
            onFinishedFn = onFinished
            return object : BridgeSessionHandle {
                override val sessionId: String = sessionId
                override fun requestCancel(reason: String) {
                    cancelledReasons.add(reason)
                }

                override fun submitImmediate(): Boolean = true
                override fun submitUserDecision(decision: UserInterventionDecision): Boolean {
                    decisions.add(decision)
                    return true
                }

                override fun notifyNetworkLost(generation: Long) {
                    networkLostGens.add(generation)
                }

                override fun notifyNetworkBound(generation: Long, localIpv4: String?) {}
                override fun awaitTermination(timeoutMs: Long): Boolean = true
            }
        }

        override fun startDebugSimulator(exposureDelaySeconds: Double, longExposure40403Count: Int): String =
            "http://127.0.0.1:18080/sony/camera"

        override fun stopDebugSimulator() {}
        override fun currentDiagnostics(): RuntimeDiagnostics = RuntimeDiagnostics()

        fun completeCurrent(finalState: String = "COMPLETED") {
            val snap = SessionSnapshot(
                sessionId = lastSessionId,
                sessionState = finalState,
                targetFrames = 3,
                finalizedFrames = if (finalState == "COMPLETED") 3 else 1,
                acknowledged = if (finalState == "COMPLETED") 3 else 1,
            )
            onFinishedFn?.invoke(snap, null)
        }
    }

    private class FakeHost : ServiceHostCallbacks {
        var foregroundStarts = 0
        var wakeLockAcquires = 0
        var wakeLockReleases = 0
        var serviceStops = 0
        val snapshots = mutableListOf<SessionSnapshot>()

        override fun onEnteringForeground(sessionId: String, config: SessionConfig) { foregroundStarts++ }
        override fun onSessionSnapshot(snapshot: SessionSnapshot) { snapshots.add(snapshot) }
        override fun onAcquireWakeLock(sessionId: String) { wakeLockAcquires++ }
        override fun onReleaseWakeLock(sessionId: String) { wakeLockReleases++ }
        override fun onServiceStopped() { serviceStops++ }
    }

    private val creds = PairingCredentials("DIRECT-a7m2", "Password1234", PairingSource.MANUAL)

    @Test
    fun elapsedIncludesWaitsAndFreezesOnFirstTerminalEvent() {
        val net = FakeNetAdapter()
        val manager = CameraConnectionManager(net, DiagnosticLog())
        val bridge = FakeBridge()
        val history = mutableListOf<HistoryEntry>()
        var now = 450L
        val coordinator = SessionCoordinator(manager, bridge, DiagnosticLog(), { now }, { history.add(it) })
        coordinator.attachHost(FakeHost())
        manager.connectForPairing(creds)
        net.lastCallback!!.onAvailable("NET-1")
        val id = coordinator.startSession(SessionConfig(targetFrames = 3, rawConfirmedOnCamera = true))
        assertNotNull(id)
        assertEquals(450L, coordinator.sessionSnapshot.value.startedElapsedMs)
        now += 13500L
        bridge.onSnapshotFn!!(SessionSnapshot(sessionState = "RUNNING", elapsedSeconds = 1.0))
        assertEquals(13.5, coordinator.sessionSnapshot.value.elapsedSeconds, 0.001)
        now += 7000L
        bridge.onSnapshotFn!!(SessionSnapshot(sessionState = "COMPLETED"))
        now += 4500L
        bridge.completeCurrent()
        bridge.completeCurrent("TERMINATED")
        assertEquals(20.5, coordinator.sessionSnapshot.value.elapsedSeconds, 0.001)
        assertEquals(20500L, history.single().durationMs)
        assertEquals(3, history.single().acknowledged)
        assertEquals(id, history.single().id)
    }

    @Test
    fun rejectsDuplicateStartsAndIgnoresStaleNotificationActions() {
        val netAdapter = FakeNetAdapter()
        val connMgr = CameraConnectionManager(netAdapter, DiagnosticLog())
        val bridge = FakeBridge()
        val host = FakeHost()
        val coordinator = SessionCoordinator(connMgr, bridge, DiagnosticLog()).apply { attachHost(host) }

        // Pair camera Wi-Fi first
        connMgr.connectForPairing(creds)
        netAdapter.lastCallback!!.onAvailable("NET-1")
        assertEquals(LeaseOwner.PAIRING, connMgr.snapshot.value.owner)

        val config = SessionConfig(mode = CaptureMode.INTERVAL, targetFrames = 3, intervalSeconds = 2.0, rawConfirmedOnCamera = true)
        val sessionId = coordinator.startSession(config)
        assertNotNull(sessionId)
        assertEquals(ForegroundServiceState.ACTIVE, coordinator.serviceState.value)
        assertEquals(LeaseOwner.SERVICE, connMgr.snapshot.value.owner)
        assertEquals(1, bridge.startedSessions)
        assertEquals(1, host.wakeLockAcquires)

        // Duplicate start rejected
        assertNull(coordinator.startSession(config))
        assertEquals(1, bridge.startedSessions)

        // Stale notification actions targeting another session ID are safely ignored
        assertFalse(coordinator.stopSession("S-stale-id", "stale stop"))
        assertFalse(coordinator.submitUserDecision("S-stale-id", UserInterventionDecision.TERMINATE))
        assertTrue(bridge.cancelledReasons.isEmpty())

        // Network loss is forwarded safely to the bridge
        netAdapter.lastCallback!!.onLost("NET-1")
        assertEquals(ConnectionState.LOST, connMgr.snapshot.value.state)
        assertEquals(1, bridge.networkLostGens.size)

        // User decision with active session ID is delivered
        assertTrue(coordinator.submitUserDecision(sessionId, UserInterventionDecision.RECONNECT))
        assertEquals(listOf(UserInterventionDecision.RECONNECT), bridge.decisions)

        // Repeated stop is safe and idempotent
        assertTrue(coordinator.stopSession(sessionId, "user stop"))
        assertEquals(ForegroundServiceState.STOPPING, coordinator.serviceState.value)
        bridge.completeCurrent("TERMINATED")

        assertEquals(ForegroundServiceState.STOPPED, coordinator.serviceState.value)
        assertEquals(ConnectionState.DISCONNECTED, connMgr.snapshot.value.state)
        assertEquals(1, host.wakeLockReleases)
        assertEquals(1, host.serviceStops)
    }

    @Test
    fun repeatedSessionStartsAndStopsCleanUpResourcesExactlyOnce() {
        val netAdapter = FakeNetAdapter()
        val connMgr = CameraConnectionManager(netAdapter, DiagnosticLog())
        val bridge = FakeBridge()
        val host = FakeHost()
        val coordinator = SessionCoordinator(connMgr, bridge, DiagnosticLog()).apply { attachHost(host) }
        val config = SessionConfig(mode = CaptureMode.IMMEDIATE, targetFrames = 2, rawConfirmedOnCamera = true)

        repeat(4) { cycle ->
            if (connMgr.snapshot.value.state != ConnectionState.BOUND) {
                connMgr.connectForPairing(creds)
                netAdapter.lastCallback!!.onAvailable("NET-$cycle")
            }
            val id = coordinator.startSession(config)
            assertNotNull(id)
            assertEquals(ForegroundServiceState.ACTIVE, coordinator.serviceState.value)
            assertEquals(LeaseOwner.SERVICE, connMgr.snapshot.value.owner)
            bridge.completeCurrent("COMPLETED")
            assertEquals(ForegroundServiceState.STOPPED, coordinator.serviceState.value)
            // Healthy BOUND lease is returned to PAIRING so consecutive sessions don't force re-pairing
            assertEquals(ConnectionState.BOUND, connMgr.snapshot.value.state)
            assertEquals(LeaseOwner.PAIRING, connMgr.snapshot.value.owner)
        }

        // Explicit user release tears down the single preserved lease exactly once
        connMgr.release("user done")
        assertEquals(ConnectionState.DISCONNECTED, connMgr.snapshot.value.state)

        assertEquals(4, bridge.startedSessions)
        assertEquals(4, host.wakeLockAcquires)
        assertEquals(4, host.wakeLockReleases)
        assertEquals(4, host.serviceStops)
        assertEquals(1, netAdapter.unregisterCount)
    }
}
