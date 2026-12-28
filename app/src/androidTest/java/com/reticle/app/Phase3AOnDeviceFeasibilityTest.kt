package com.reticle.app

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Debug
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.reticle.app.ui.MainActivity
import androidx.lifecycle.Lifecycle
import com.reticle.app.bridge.BridgeNetworkHooks
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.notification.SessionNotificationController
import com.reticle.app.service.CaptureForegroundService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Physical Android (Galaxy S24 Ultra) instrumented feasibility & integration tests.
 *
 * Uses the debug-only loopback Sony HTTP simulator (never actuates a physical camera).
 */
@RunWith(AndroidJUnit4::class)
class Phase3AOnDeviceFeasibilityTest {

    private val app: ReticleApplication
        get() = ApplicationProvider.getApplicationContext<ReticleApplication>()

    private val noOpHooks = object : BridgeNetworkHooks {
        override fun isNetworkBound(): Boolean = true
        override fun getLocalIpv4(): String = "127.0.0.1"
        override fun acquireMulticastLock(): Boolean = true
        override fun releaseMulticastLock() {}
        override fun requestCameraNetworkForRecovery(timeoutSeconds: Double): Boolean = true
    }

    @Test
    fun chaquopyRuntimeSimulatorDiscoveryAndBridgeOverhead() {
        val bridge = app.pythonBridge
        val diag = bridge.initializeRuntime()
        assertNotNull(diag.pythonInitMs)
        assertEquals("1.0.0", diag.engineVersion)
        assertTrue(diag.pythonVersion?.startsWith("3.11") == true)

        val simEndpoint = bridge.startDebugSimulator(exposureDelaySeconds = 0.0, longExposure40403Count = 0)
        assertNotNull(simEndpoint)
        try {
            val disc = bridge.discoverAndVerify("127.0.0.1", simEndpoint, isSimulated = true, networkHooks = noOpHooks)
            assertTrue("Expected simulator discovery ok, got ${disc.error}", disc.ok)
            assertTrue(disc.readyForCapture)
            assertTrue(disc.isSimulated)

            val snapLatenciesUs = CopyOnWriteArrayList<Long>()
            val done = CountDownLatch(1)
            var finalSnap: SessionSnapshot? = null

            val config = SessionConfig(
                mode = CaptureMode.IMMEDIATE,
                targetFrames = 50,
                rawConfirmedOnCamera = true,
                endpointOverride = simEndpoint,
                useDebugSimulator = true,
            )

            val t0 = System.nanoTime()
            bridge.startSession(
                sessionId = "S-android-bench50",
                config = config,
                initialNetworkBound = true,
                initialLocalIpv4 = "127.0.0.1",
                networkHooks = noOpHooks,
                onSnapshot = {
                    snapLatenciesUs.add(bridge.currentDiagnostics().lastBridgeParseMicros)
                },
                onFinished = { snap, err ->
                    assertTrue("Unexpected error: $err", err == null)
                    finalSnap = snap
                    done.countDown()
                },
            )

            assertTrue("50-frame simulated session timed out", done.await(30, TimeUnit.SECONDS))
            val wallMs = (System.nanoTime() - t0) / 1_000_000.0
            assertEquals("COMPLETED", finalSnap?.sessionState)
            assertEquals(50, finalSnap?.acknowledged)
            assertEquals(0, finalSnap?.failed)
            assertEquals(0, finalSnap?.ambiguous)

            val sorted = snapLatenciesUs.sorted()
            val p50 = sorted[sorted.size / 2]
            val p95 = sorted[(sorted.size * 95) / 100]
            val max = sorted.last()
            Log.i(
                TAG,
                "METRIC_BRIDGE_50F wallMs=${"%.1f".format(wallMs)} snapshots=${sorted.size} parseP50Us=$p50 parseP95Us=$p95 parseMaxUs=$max",
            )
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    @Test
    fun repeatedSessionsMemoryStabilityOnDevice() {
        val bridge = app.pythonBridge
        bridge.initializeRuntime()
        val simEndpoint = bridge.startDebugSimulator(exposureDelaySeconds = 0.0, longExposure40403Count = 0)
        assertNotNull(simEndpoint)
        try {
            val pssSamplesMb = mutableListOf<Double>()
            val nativePssSamplesMb = mutableListOf<Double>()
            val heapSamplesMb = mutableListOf<Double>()

            fun sampleMemory() {
                val mi = Debug.MemoryInfo()
                Debug.getMemoryInfo(mi)
                pssSamplesMb.add(mi.totalPss / 1024.0)
                nativePssSamplesMb.add(mi.nativePss / 1024.0)
                val rt = Runtime.getRuntime()
                heapSamplesMb.add((rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0))
            }

            sampleMemory() // baseline before sessions

            repeat(5) { idx ->
                val done = CountDownLatch(1)
                var finalSnap: SessionSnapshot? = null
                bridge.startSession(
                    sessionId = "S-repeat-$idx",
                    config = SessionConfig(
                        mode = CaptureMode.IMMEDIATE,
                        targetFrames = 20,
                        rawConfirmedOnCamera = true,
                        endpointOverride = simEndpoint,
                        useDebugSimulator = true,
                    ),
                    initialNetworkBound = true,
                    initialLocalIpv4 = "127.0.0.1",
                    networkHooks = noOpHooks,
                    onSnapshot = {},
                    onFinished = { snap, _ ->
                        finalSnap = snap
                        done.countDown()
                    },
                )
                assertTrue(done.await(20, TimeUnit.SECONDS))
                assertEquals("COMPLETED", finalSnap?.sessionState)
                assertEquals(20, finalSnap?.acknowledged)
                sampleMemory()
            }

            Log.i(
                TAG,
                "METRIC_REPEAT_MEM totalPssMb=${pssSamplesMb.map { "%.1f".format(it) }} " +
                    "nativePssMb=${nativePssSamplesMb.map { "%.1f".format(it) }} " +
                    "javaHeapMb=${heapSamplesMb.map { "%.1f".format(it) }}",
            )
            // Native heap should remain stable without unbounded leak across 5 sessions
            val nativeGrowthMb = nativePssSamplesMb.last() - nativePssSamplesMb.first()
            assertTrue("Unexpected native PSS growth: $nativeGrowthMb MiB", nativeGrowthMb < 25.0)
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    @Test
    fun foregroundServiceIntervalLongExposureLiveUpdatesAndDuplicateRejection() {
        val bridge = app.pythonBridge
        bridge.initializeRuntime()
        val simEndpoint = bridge.startDebugSimulator(exposureDelaySeconds = 0.08, longExposure40403Count = 1)
        assertNotNull(simEndpoint)

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val canPromote = if (Build.VERSION.SDK_INT >= 36) nm.canPostPromotedNotifications() else false

        try {
            val config = SessionConfig(
                mode = CaptureMode.INTERVAL,
                targetFrames = 4,
                intervalSeconds = 0.4,
                rawConfirmedOnCamera = true,
                endpointOverride = simEndpoint,
                useDebugSimulator = true,
            )

            // Launch via real ForegroundService start intent
            ContextCompat.startForegroundService(app, CaptureForegroundService.createStartIntent(app, config))

            // Wait until ACTIVE
            val activeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (app.sessionCoordinator.serviceState.value != ForegroundServiceState.ACTIVE &&
                System.nanoTime() < activeDeadline
            ) {
                Thread.sleep(25)
            }
            assertEquals(ForegroundServiceState.ACTIVE, app.sessionCoordinator.serviceState.value)
            val firstSessionId = app.sessionCoordinator.activeSessionId()
            assertNotNull(firstSessionId)

            // Duplicate start command while ACTIVE must be rejected
            val dupResult = app.sessionCoordinator.startSession(config)
            assertEquals(null, dupResult)
            assertEquals(firstSessionId, app.sessionCoordinator.activeSessionId())

            // Inspect live ongoing notification on Android 16/17 while ACTIVE
            Thread.sleep(250)
            val activeNotif = nm.activeNotifications.firstOrNull {
                it.id == SessionNotificationController.ONGOING_NOTIFICATION_ID
            }?.notification
            val hasPromotable = if (Build.VERSION.SDK_INT >= 36 && activeNotif != null) {
                activeNotif.hasPromotableCharacteristics()
            } else {
                false
            }
            val flagPromoted = if (Build.VERSION.SDK_INT >= 36 && activeNotif != null) {
                (activeNotif.flags and Notification.FLAG_PROMOTED_ONGOING) != 0
            } else {
                false
            }
            val delivery = app.notificationController.deliveryStatus.value
            Log.i(
                TAG,
                "METRIC_LIVE_UPDATES sdk=${Build.VERSION.SDK_INT} canPostPromoted=$canPromote " +
                    "activeNotifPresent=${activeNotif != null} hasPromotableChars=$hasPromotable " +
                    "flagPromotedOngoing=$flagPromoted deliveryNote=${delivery.lastDeliveryNote}",
            )

            // Wait for session completion and clean service teardown -> STOPPED
            val doneDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(25)
            while (app.sessionCoordinator.serviceState.value != ForegroundServiceState.STOPPED &&
                System.nanoTime() < doneDeadline
            ) {
                Thread.sleep(50)
            }
            assertEquals(ForegroundServiceState.STOPPED, app.sessionCoordinator.serviceState.value)

            val finalSnap = app.sessionCoordinator.sessionSnapshot.value
            assertEquals("COMPLETED", finalSnap.sessionState)
            assertEquals(4, finalSnap.finalizedFrames)
            assertEquals(4, finalSnap.acknowledged)
            assertEquals(0, finalSnap.failed)
            assertEquals(0, finalSnap.ambiguous)

            // Ongoing notification must be removed after completion
            Thread.sleep(200)
            val lingeringOngoing = nm.activeNotifications.any {
                it.id == SessionNotificationController.ONGOING_NOTIFICATION_ID
            }
            assertFalse("Ongoing notification should be removed after session completion", lingeringOngoing)
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    @Test
    fun safeCancellationDuringActiveLongExposureOnDevice() {
        val bridge = app.pythonBridge
        bridge.initializeRuntime()
        val simEndpoint = bridge.startDebugSimulator(exposureDelaySeconds = 0.25, longExposure40403Count = 2)
        assertNotNull(simEndpoint)
        try {
            val done = CountDownLatch(1)
            val capturingSeen = CountDownLatch(1)
            var finalSnap: SessionSnapshot? = null

            val handle = bridge.startSession(
                sessionId = "S-cancel-long",
                config = SessionConfig(
                    mode = CaptureMode.IMMEDIATE,
                    targetFrames = 5,
                    rawConfirmedOnCamera = true,
                    endpointOverride = simEndpoint,
                    useDebugSimulator = true,
                ),
                initialNetworkBound = true,
                initialLocalIpv4 = "127.0.0.1",
                networkHooks = noOpHooks,
                onSnapshot = { snap ->
                    if (snap.engineState == "CAPTURING") {
                        capturingSeen.countDown()
                    }
                },
                onFinished = { snap, _ ->
                    finalSnap = snap
                    done.countDown()
                },
            )

            assertTrue("Expected CAPTURING state", capturingSeen.await(5, TimeUnit.SECONDS))
            val cancelT0 = System.nanoTime()
            handle.requestCancel("on-device cancel during 40403")
            assertTrue("Cancellation timed out", done.await(10, TimeUnit.SECONDS))
            val cancelMs = ((System.nanoTime() - cancelT0) / 1_000_000.0).roundToInt()

            assertEquals("TERMINATED", finalSnap?.sessionState)
            assertTrue("Should not continue past frame 1", (finalSnap?.finalizedFrames ?: 99) <= 1)
            Log.i(TAG, "METRIC_CANCEL_EXPOSURE cancelMs=$cancelMs finalized=${finalSnap?.finalizedFrames} amb=${finalSnap?.ambiguous}")
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    @Test
    fun schedulerResponsivenessAndJitterOnDevice() {
        val bridge = app.pythonBridge
        bridge.initializeRuntime()
        val simEndpoint = bridge.startDebugSimulator(exposureDelaySeconds = 0.0, longExposure40403Count = 0)
        assertNotNull(simEndpoint)
        try {
            val dispatchTimesNs = CopyOnWriteArrayList<Long>()
            val done = CountDownLatch(1)
            var finalSnap: SessionSnapshot? = null
            var lastCapturingId: String? = null

            bridge.startSession(
                sessionId = "S-jitter-arm64",
                config = SessionConfig(
                    mode = CaptureMode.INTERVAL,
                    targetFrames = 15,
                    intervalSeconds = 0.25,
                    rawConfirmedOnCamera = true,
                    endpointOverride = simEndpoint,
                    useDebugSimulator = true,
                ),
                initialNetworkBound = true,
                initialLocalIpv4 = "127.0.0.1",
                networkHooks = noOpHooks,
                onSnapshot = { snap ->
                    if (snap.engineState == "CAPTURING" && snap.currentFrameId != null && snap.currentFrameId != lastCapturingId) {
                        lastCapturingId = snap.currentFrameId
                        dispatchTimesNs.add(System.nanoTime())
                    }
                },
                onFinished = { snap, _ ->
                    finalSnap = snap
                    done.countDown()
                },
            )

            assertTrue("Jitter test timed out", done.await(20, TimeUnit.SECONDS))
            assertEquals("COMPLETED", finalSnap?.sessionState)
            assertEquals(15, finalSnap?.acknowledged)

            val gapsMs = mutableListOf<Double>()
            for (i in 1 until dispatchTimesNs.size) {
                gapsMs.add((dispatchTimesNs[i] - dispatchTimesNs[i - 1]) / 1_000_000.0)
            }
            val absJitterMs = gapsMs.map { kotlin.math.abs(it - 250.0) }.sorted()
            val p50 = absJitterMs[absJitterMs.size / 2]
            val p95 = absJitterMs[(absJitterMs.size * 95) / 100]
            val max = absJitterMs.last()
            Log.i(
                TAG,
                "METRIC_SCHEDULER_JITTER targetIntervalMs=250.0 samples=${absJitterMs.size} " +
                    "jitterP50Ms=${"%.2f".format(p50)} jitterP95Ms=${"%.2f".format(p95)} jitterMaxMs=${"%.2f".format(max)} " +
                    "missedSlots=${finalSnap?.summary?.missedSlots ?: -1}",
            )
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    @Test
    fun activityRecreationAndBackgroundForegroundPreservesActiveSession() {
        val bridge = app.pythonBridge
        bridge.initializeRuntime()
        val simEndpoint = bridge.startDebugSimulator(exposureDelaySeconds = 0.1, longExposure40403Count = 0)
        assertNotNull(simEndpoint)

        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val config = SessionConfig(
                    mode = CaptureMode.INTERVAL,
                    targetFrames = 6,
                    intervalSeconds = 0.5,
                    rawConfirmedOnCamera = true,
                    endpointOverride = simEndpoint,
                    useDebugSimulator = true,
                )
                ContextCompat.startForegroundService(app, CaptureForegroundService.createStartIntent(app, config))

                val activeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                while (app.sessionCoordinator.serviceState.value != ForegroundServiceState.ACTIVE &&
                    System.nanoTime() < activeDeadline
                ) {
                    Thread.sleep(25)
                }
                val sessionId = app.sessionCoordinator.activeSessionId()
                assertNotNull(sessionId)

                // Move Activity to background (CREATED), recreate it, and return to foreground (RESUMED)
                scenario.moveToState(Lifecycle.State.CREATED)
                Thread.sleep(400)
                scenario.recreate()
                scenario.moveToState(Lifecycle.State.RESUMED)

                // Exact same session must still own the worker (or have cleanly completed without duplicating)
                val activeAfter = app.sessionCoordinator.activeSessionId()
                if (activeAfter != null) {
                    assertEquals(sessionId, activeAfter)
                }

                val doneDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (app.sessionCoordinator.serviceState.value != ForegroundServiceState.STOPPED &&
                    System.nanoTime() < doneDeadline
                ) {
                    Thread.sleep(50)
                }
                val finalSnap = app.sessionCoordinator.sessionSnapshot.value
                assertEquals(sessionId, finalSnap.sessionId)
                assertEquals("COMPLETED", finalSnap.sessionState)
                assertEquals(6, finalSnap.acknowledged)
                Log.i(TAG, "METRIC_LIFECYCLE_RECREATE sessionId=$sessionId ack=${finalSnap.acknowledged} state=${finalSnap.sessionState}")
            }
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    companion object {
        private const val TAG = "ReticleOnDeviceTest"
    }
}
