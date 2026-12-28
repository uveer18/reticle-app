package com.reticle.app.network

import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.LeaseOwner
import com.reticle.app.model.PairingCredentials
import com.reticle.app.model.PairingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CameraConnectionManagerTest {

    private class FakeNetworkHandle(val id: Int) : PlatformNetworkHandle

    private class FakePlatformNetworkAdapter : PlatformNetworkAdapter {
        var nextHandleId = 1
        var bindResult = true
        var ipv4ToReturn: String? = "192.168.122.10"
        val callbacks = mutableListOf<Pair<FakeNetworkHandle, PlatformNetworkCallback>>()
        val unregistered = mutableListOf<Int>()
        val boundHistory = mutableListOf<Any?>()
        var multicastAcquires = 0
        var multicastReleases = 0
        var multicastHeld = false

        override fun requestCameraWifi(
            ssid: String,
            password: String,
            timeoutMs: Long,
            callback: PlatformNetworkCallback,
        ): PlatformNetworkHandle {
            val handle = FakeNetworkHandle(nextHandleId++)
            callbacks.add(handle to callback)
            return handle
        }

        override fun unregisterCallback(handle: PlatformNetworkHandle) {
            unregistered.add((handle as FakeNetworkHandle).id)
        }

        override fun bindProcessToNetwork(networkToken: Any?): Boolean {
            boundHistory.add(networkToken)
            return if (networkToken == null) true else bindResult
        }

        override fun extractLocalIpv4(networkToken: Any): String? = ipv4ToReturn

        override fun acquireMulticastLock(): Boolean {
            multicastAcquires++
            multicastHeld = true
            return true
        }

        override fun releaseMulticastLock() {
            multicastReleases++
            multicastHeld = false
        }
    }

    private val testCreds = PairingCredentials("DIRECT-a7m2", "Password1234", PairingSource.MANUAL)

    @Test
    fun acquisitionLeaseHandoffAndExactOnceRelease() {
        val adapter = FakePlatformNetworkAdapter()
        val mgr = CameraConnectionManager(adapter, DiagnosticLog())
        val events = mutableListOf<String>()
        mgr.setEventListener(object : ConnectionEventListener {
            override fun onNetworkBound(generation: Long, localIpv4: String?) {
                events.add("BOUND:$generation:$localIpv4")
            }

            override fun onNetworkLost(generation: Long) {
                events.add("LOST:$generation")
            }
        })

        val gen = mgr.connectForPairing(testCreds)
        assertEquals(ConnectionState.CONNECTING, mgr.snapshot.value.state)
        assertEquals(LeaseOwner.PAIRING, mgr.snapshot.value.owner)

        val (handle1, cb1) = adapter.callbacks.last()
        cb1.onAvailable("NET-1")
        assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
        assertEquals("192.168.122.10", mgr.snapshot.value.localIpv4)
        assertEquals(listOf("BOUND:$gen:192.168.122.10"), events)

        // Transfer lease to Foreground Service without disconnect/reconnect
        assertTrue(mgr.transferLeaseToService())
        assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
        assertEquals(LeaseOwner.SERVICE, mgr.snapshot.value.owner)
        assertEquals(1, adapter.callbacks.size)

        // Scoped multicast lock acquire/release
        assertTrue(mgr.acquireMulticastLock())
        assertTrue(adapter.multicastHeld)
        mgr.releaseMulticastLock()
        assertFalse(adapter.multicastHeld)

        // Release twice -> exact-once unregister
        mgr.release("done")
        mgr.release("duplicate")
        assertEquals(ConnectionState.DISCONNECTED, mgr.snapshot.value.state)
        assertEquals(LeaseOwner.NONE, mgr.snapshot.value.owner)
        assertEquals(listOf(handle1.id), adapter.unregistered)
        assertNull(adapter.boundHistory.last())
    }

    @Test
    fun pairingRejectionAndCancellationReleaseResources() {
        val adapter = FakePlatformNetworkAdapter()
        val mgr = CameraConnectionManager(adapter, DiagnosticLog())

        mgr.connectForPairing(testCreds)
        val (handle1, cb1) = adapter.callbacks.last()
        cb1.onUnavailable()

        assertEquals(ConnectionState.DISCONNECTED, mgr.snapshot.value.state)
        assertEquals(listOf(handle1.id), adapter.unregistered)

        // Start a second pairing and cancel before approval completes
        mgr.connectForPairing(testCreds)
        val (handle2, cb2) = adapter.callbacks.last()
        mgr.release("user cancelled")
        assertEquals(ConnectionState.DISCONNECTED, mgr.snapshot.value.state)
        assertEquals(listOf(handle1.id, handle2.id), adapter.unregistered)

        // Delayed callback from cancelled request is ignored
        cb2.onAvailable("NET-STALE")
        assertEquals(ConnectionState.DISCONNECTED, mgr.snapshot.value.state)
    }

    @Test
    fun staleAndDuplicateCallbacksAreIgnored() {
        val adapter = FakePlatformNetworkAdapter()
        val mgr = CameraConnectionManager(adapter, DiagnosticLog())
        var boundCount = 0
        var lostCount = 0
        mgr.setEventListener(object : ConnectionEventListener {
            override fun onNetworkBound(generation: Long, localIpv4: String?) { boundCount++ }
            override fun onNetworkLost(generation: Long) { lostCount++ }
        })

        mgr.connectForPairing(testCreds)
        val (_, cb1) = adapter.callbacks[0]
        // Superseded by a second pairing attempt before cb1 completes
        mgr.connectForPairing(testCreds)
        val (_, cb2) = adapter.callbacks[1]

        // Stale cb1 fires late -> ignored
        cb1.onAvailable("NET-OLD")
        assertEquals(ConnectionState.CONNECTING, mgr.snapshot.value.state)
        assertEquals(0, boundCount)

        // Current cb2 fires twice -> duplicate ignored
        cb2.onAvailable("NET-2")
        cb2.onAvailable("NET-2")
        assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
        assertEquals(1, boundCount)

        // Stale cb1 onLost ignored
        cb1.onLost("NET-OLD")
        assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
        assertEquals(0, lostCount)

        // Wrong token onLost ignored
        cb2.onLost("NET-OTHER")
        assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
        assertEquals(0, lostCount)

        // Real onLost transitions BOUND -> LOST once, duplicate onLost ignored
        cb2.onLost("NET-2")
        cb2.onLost("NET-2")
        assertEquals(ConnectionState.LOST, mgr.snapshot.value.state)
        assertEquals(1, lostCount)
    }

    @Test
    fun recoveryReconnectTransitionsLostToConnectingToBoundOrLost() {
        val adapter = FakePlatformNetworkAdapter()
        val mgr = CameraConnectionManager(adapter, DiagnosticLog())

        mgr.connectForPairing(testCreds)
        adapter.callbacks.last().second.onAvailable("NET-1")
        assertTrue(mgr.transferLeaseToService())

        // Simulate Wi-Fi loss while multicast lock was held
        assertTrue(mgr.acquireMulticastLock())
        adapter.callbacks.last().second.onLost("NET-1")
        assertEquals(ConnectionState.LOST, mgr.snapshot.value.state)
        assertFalse(adapter.multicastHeld)

        // First recovery attempt fails (onUnavailable -> back to LOST, not DISCONNECTED)
        val exec = Executors.newSingleThreadExecutor()
        val f1 = exec.submit<Boolean> { mgr.attemptRecoveryReconnectBlocking(2_000L) }
        waitUntil { adapter.callbacks.size == 2 }
        adapter.callbacks[1].second.onUnavailable()
        assertFalse(f1.get(3, TimeUnit.SECONDS))
        assertEquals(ConnectionState.LOST, mgr.snapshot.value.state)

        // Second recovery attempt succeeds (LOST -> CONNECTING -> BOUND)
        val f2 = exec.submit<Boolean> { mgr.attemptRecoveryReconnectBlocking(2_000L) }
        waitUntil { adapter.callbacks.size == 3 }
        adapter.callbacks[2].second.onAvailable("NET-3")
        assertTrue(f2.get(3, TimeUnit.SECONDS))
        assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
        exec.shutdownNow()
    }

    @Test
    fun repeatedPairingAndReleaseCyclesStayClean() {
        val adapter = FakePlatformNetworkAdapter()
        val mgr = CameraConnectionManager(adapter, DiagnosticLog())

        repeat(5) { idx ->
            mgr.connectForPairing(testCreds)
            adapter.callbacks.last().second.onAvailable("NET-$idx")
            assertEquals(ConnectionState.BOUND, mgr.snapshot.value.state)
            mgr.release("cycle $idx")
            assertEquals(ConnectionState.DISCONNECTED, mgr.snapshot.value.state)
        }
        assertEquals(5, adapter.unregistered.size)
    }

    @Test
    fun networkLossNotifiesBridgeBeforeUnbindingProcessNetwork() {
        val order = mutableListOf<String>()
        val adapter = object : PlatformNetworkAdapter {
            var cb: PlatformNetworkCallback? = null
            override fun requestCameraWifi(ssid: String, password: String, timeoutMs: Long, callback: PlatformNetworkCallback): PlatformNetworkHandle {
                cb = callback
                return FakeNetworkHandle(1)
            }

            override fun unregisterCallback(handle: PlatformNetworkHandle) {}
            override fun bindProcessToNetwork(networkToken: Any?): Boolean {
                if (networkToken == null) order.add("UNBIND_PROCESS")
                return true
            }

            override fun extractLocalIpv4(networkToken: Any): String = "192.168.122.10"
            override fun acquireMulticastLock(): Boolean = true
            override fun releaseMulticastLock() {}
        }

        val mgr = CameraConnectionManager(adapter, DiagnosticLog())
        mgr.setEventListener(object : ConnectionEventListener {
            override fun onNetworkBound(generation: Long, localIpv4: String?) {}
            override fun onNetworkLost(generation: Long) {
                order.add("NOTIFY_BRIDGE_LOST")
            }
        })

        mgr.connectForPairing(testCreds)
        adapter.cb!!.onAvailable("NET-1")
        adapter.cb!!.onLost("NET-1")

        assertEquals(listOf("NOTIFY_BRIDGE_LOST", "UNBIND_PROCESS"), order)
    }

    @Test
    fun refusesFallbackWhenBindProcessToNetworkFails() {
        val adapter = FakePlatformNetworkAdapter().apply { bindResult = false }
        val mgr = CameraConnectionManager(adapter, DiagnosticLog())
        mgr.connectForPairing(testCreds)
        adapter.callbacks.last().second.onAvailable("NET-1")
        assertEquals(ConnectionState.DISCONNECTED, mgr.snapshot.value.state)
        assertFalse(mgr.isBound())
    }

    private fun waitUntil(predicate: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (System.nanoTime() < deadline) {
            if (predicate()) return
            Thread.sleep(10)
        }
        throw AssertionError("Condition not met within timeout")
    }
}
