package com.reticle.app.notification

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.InterventionSnapshot
import com.reticle.app.model.SessionSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationPolicyAndControllerTest {

    @Test
    fun policyKeepsProgressAndRecoverySilentAndDeduplicatesAlerts() {
        val tracker = NotificationPolicyTracker()

        val init = tracker.evaluate(SessionSnapshot(sessionId = "S1", sessionState = "INITIALIZING", targetFrames = 5))
        assertEquals(NotificationActionKind.SILENT_PROGRESS_UPDATE, init.kind)
        assertFalse(init.shouldAlert)

        val progress = tracker.evaluate(
            SessionSnapshot(sessionId = "S1", sessionState = "RUNNING", targetFrames = 5, finalizedFrames = 2, acknowledged = 2),
        )
        assertEquals(NotificationActionKind.SILENT_PROGRESS_UPDATE, progress.kind)
        assertFalse(progress.shouldAlert)

        // Automatic recovery and successful recovery must remain silent
        val recovering = tracker.evaluate(
            SessionSnapshot(sessionId = "S1", sessionState = "RUNNING", recoveryState = "RECOVERING", targetFrames = 5, finalizedFrames = 2),
        )
        assertEquals(NotificationActionKind.SILENT_PROGRESS_UPDATE, recovering.kind)
        assertFalse(recovering.shouldAlert)

        val recovered = tracker.evaluate(
            SessionSnapshot(sessionId = "S1", sessionState = "RUNNING", recoveryState = "INACTIVE", targetFrames = 5, finalizedFrames = 2),
        )
        assertEquals(NotificationActionKind.SILENT_PROGRESS_UPDATE, recovered.kind)
        assertFalse(recovered.shouldAlert)

        // Intervention alerts exactly once for a given sequence
        val intervention = InterventionSnapshot(1, "running", "Recovery exhausted", false, 2, 5, "F0003")
        val firstInt = tracker.evaluate(
            SessionSnapshot(sessionId = "S1", sessionState = "SUSPENDED", recoveryState = "AWAITING_USER", targetFrames = 5, finalizedFrames = 2, intervention = intervention),
        )
        assertEquals(NotificationActionKind.INTERVENTION_ALERT_AND_ONGOING, firstInt.kind)
        assertTrue(firstInt.shouldAlert)

        val repeatInt = tracker.evaluate(
            SessionSnapshot(sessionId = "S1", sessionState = "SUSPENDED", recoveryState = "AWAITING_USER", targetFrames = 5, finalizedFrames = 2, intervention = intervention),
        )
        assertEquals(NotificationActionKind.INTERVENTION_ALERT_AND_ONGOING, repeatInt.kind)
        assertFalse(repeatInt.shouldAlert)

        // Completion alerts once and removes ongoing
        val done1 = tracker.evaluate(SessionSnapshot(sessionId = "S1", sessionState = "COMPLETED", targetFrames = 5, finalizedFrames = 5, acknowledged = 5))
        assertEquals(NotificationActionKind.COMPLETION_ALERT_REMOVE_ONGOING, done1.kind)
        assertTrue(done1.shouldAlert)
        assertTrue(done1.removeOngoing)

        val done2 = tracker.evaluate(SessionSnapshot(sessionId = "S1", sessionState = "COMPLETED", targetFrames = 5, finalizedFrames = 5, acknowledged = 5))
        assertFalse(done2.shouldAlert)

        // User-requested cancellation is silent and removes ongoing
        val cancelled = tracker.evaluate(SessionSnapshot(sessionId = "S2", sessionState = "TERMINATED", targetFrames = 5, finalizedFrames = 1))
        assertEquals(NotificationActionKind.SILENT_TERMINATION_REMOVE_ONGOING, cancelled.kind)
        assertFalse(cancelled.shouldAlert)
        assertTrue(cancelled.removeOngoing)
    }

    @Test
    fun permissionDenialHandledGracefullyWithoutFalseDeliveryClaim() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val controller = SessionNotificationController(app, DiagnosticLog())
        controller.handleSnapshot(
            SessionSnapshot(
                sessionId = "S-denied",
                sessionState = "RUNNING",
                targetFrames = 3,
                finalizedFrames = 1,
                acknowledged = 1,
            ),
        )

        val status = controller.deliveryStatus.value
        assertFalse(status.notificationsPermitted)
        assertFalse(status.lastNotificationDelivered)
        assertTrue(status.lastDeliveryNote.contains("denied", ignoreCase = true))

        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertEquals(0, Shadows.shadowOf(nm).allNotifications.size)
    }

    @Test
    fun permissionGrantedDeliversSilentProgressThenSingleCompletionAlert() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        shadowApp.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val controller = SessionNotificationController(app, DiagnosticLog())
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)

        // Progress updates reuse the same ONGOING_NOTIFICATION_ID
        controller.handleSnapshot(
            SessionSnapshot(sessionId = "S-ok", sessionState = "RUNNING", targetFrames = 3, finalizedFrames = 1, acknowledged = 1),
        )
        controller.handleSnapshot(
            SessionSnapshot(sessionId = "S-ok", sessionState = "RUNNING", targetFrames = 3, finalizedFrames = 2, acknowledged = 2),
        )
        assertTrue(controller.deliveryStatus.value.lastNotificationDelivered)
        assertEquals(1, shadowNm.allNotifications.size)

        // Completion removes ongoing and posts completion alert
        controller.handleSnapshot(
            SessionSnapshot(sessionId = "S-ok", sessionState = "COMPLETED", targetFrames = 3, finalizedFrames = 3, acknowledged = 2, failed = 1),
        )
        assertEquals(1, shadowNm.allNotifications.size)
        assertTrue(shadowNm.getNotification(SessionNotificationController.ONGOING_NOTIFICATION_ID) == null)
        assertTrue(shadowNm.getNotification(SessionNotificationController.ALERT_NOTIFICATION_ID) != null)
    }
}
