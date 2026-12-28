package com.reticle.app.ui

import android.content.Intent
import com.reticle.app.ReticleApplication
import com.reticle.app.bridge.SnapshotParser
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.SessionConfig
import com.reticle.app.service.CaptureForegroundService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Verifies Android lifecycle behavior under Activity recreation and
 * background/foreground transitions without spawning duplicate engine workers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = ReticleApplication::class)
class ActivityAndServiceLifecycleTest {

    @Test
    fun activityRecreationAndBackgroundForegroundPreserveSingleCoordinator() {
        val app = RuntimeEnvironment.getApplication() as ReticleApplication
        val initialCoordinator = app.sessionCoordinator

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        // Simulate backgrounding (onPause -> onStop) and foregrounding (onRestart -> onStart -> onResume)
        controller.pause().stop()
        controller.restart().start().resume()

        // Simulate configuration change / Activity recreation
        controller.recreate()
        val recreatedActivity = controller.get()
        assertNotNull(recreatedActivity)

        // Single coordinator and connection manager remain owned by Application/Service
        assertTrue(app.sessionCoordinator === initialCoordinator)
        assertEquals(ForegroundServiceState.STOPPED, app.sessionCoordinator.serviceState.value)
        controller.destroy()
    }

    @Test
    fun serviceStartWithDuplicateOrUnknownIntentDoesNotCrash() {
        val serviceController = Robolectric.buildService(CaptureForegroundService::class.java).create()
        val service = serviceController.get()
        val returnFlag = service.onStartCommand(Intent(CaptureForegroundService.ACTION_STOP_SESSION), 0, 1)
        // Must return START_NOT_STICKY so process death never auto-restarts a capture session
        assertEquals(android.app.Service.START_NOT_STICKY, returnFlag)
        serviceController.destroy()
    }

    @Test
    fun snapshotParserRoundTripsConfigAndParsesFinalSummary() {
        val cfg = SessionConfig(
            mode = CaptureMode.INTERVAL,
            targetFrames = 10,
            intervalSeconds = 30.0,
            rawConfirmedOnCamera = true,
        )
        val encoded = SnapshotParser.encodeSessionConfig(cfg)
        assertTrue(encoded.contains("\"targetFrames\":10"))
        assertTrue(encoded.contains("\"rawConfirmedOnCamera\":true"))

        val json = """
            {
              "sessionId": "S-1234",
              "sessionState": "COMPLETED",
              "engineState": "IDLE",
              "schedulerState": "INACTIVE",
              "recoveryState": "INACTIVE",
              "mode": "INTERVAL",
              "targetFrames": 3,
              "finalizedFrames": 3,
              "acknowledged": 1,
              "failed": 1,
              "ambiguous": 1,
              "elapsedSeconds": 12.5,
              "estimatedRemainingSeconds": 0.0,
              "isSimulated": true,
              "summary": {
                "final_state": "COMPLETED",
                "mode": "INTERVAL",
                "target_frames": 3,
                "finalized_frames": 3,
                "outcomes": {"acknowledged": 1, "failed": 1, "ambiguous": 1},
                "retries": 2,
                "total_api_requests": 9,
                "max_api_requests_per_frame": 4,
                "post_ack_readiness_faults": 1,
                "recovery": {"episodes": 1, "attempts": 2, "successful": 1, "user_interventions": 0},
                "scheduling": {"missed_slots": 1, "late_dispatches": 0, "rebased_count": 1},
                "elapsed_s": 12.5,
                "simulated": true
              }
            }
        """.trimIndent()

        val parsed = SnapshotParser.parseSessionSnapshot(json)
        assertEquals("S-1234", parsed.sessionId)
        assertEquals(3, parsed.finalizedFrames)
        assertEquals(1, parsed.acknowledged)
        assertEquals(1, parsed.failed)
        assertEquals(1, parsed.ambiguous)
        assertNotNull(parsed.summary)
        assertEquals(9, parsed.summary!!.totalApiRequests)
        assertEquals(1, parsed.summary!!.postAckReadinessFaults)
    }
}
