package com.reticle.app.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.reticle.app.R
import com.reticle.app.diagnostics.DiagnosticLog
import com.reticle.app.model.NotificationDeliveryStatus
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.service.CaptureForegroundService
import com.reticle.app.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToInt

enum class NotificationActionKind {
    NONE,
    SILENT_PROGRESS_UPDATE,
    INTERVENTION_ALERT_AND_ONGOING,
    COMPLETION_ALERT_REMOVE_ONGOING,
    SILENT_TERMINATION_REMOVE_ONGOING,
}

data class NotificationDecision(
    val kind: NotificationActionKind,
    val shouldAlert: Boolean,
    val removeOngoing: Boolean,
    val interventionKey: String? = null,
)

/**
 * Pure, deterministic notification-policy state machine implementing Diagram 13
 * and Section 10 notification rules.
 */
class NotificationPolicyTracker {
    private val alertedInterventions = mutableSetOf<String>()
    private val alertedCompletions = mutableSetOf<String>()

    fun evaluate(snapshot: SessionSnapshot): NotificationDecision {
        if (snapshot.sessionId.isBlank()) {
            return NotificationDecision(NotificationActionKind.NONE, shouldAlert = false, removeOngoing = false)
        }

        if (snapshot.sessionState == "COMPLETED") {
            val firstAlert = alertedCompletions.add(snapshot.sessionId)
            return NotificationDecision(
                kind = NotificationActionKind.COMPLETION_ALERT_REMOVE_ONGOING,
                shouldAlert = firstAlert,
                removeOngoing = true,
            )
        }

        if (snapshot.sessionState == "TERMINATED") {
            return NotificationDecision(
                kind = NotificationActionKind.SILENT_TERMINATION_REMOVE_ONGOING,
                shouldAlert = false,
                removeOngoing = true,
            )
        }

        val intervention = snapshot.intervention
        if (snapshot.isAwaitingUser && intervention != null) {
            val key = "${snapshot.sessionId}:${intervention.sequence}"
            val firstAlert = alertedInterventions.add(key)
            return NotificationDecision(
                kind = NotificationActionKind.INTERVENTION_ALERT_AND_ONGOING,
                shouldAlert = firstAlert,
                removeOngoing = false,
                interventionKey = key,
            )
        }

        // Ordinary progress, initialization, automatic recovery, and successful recovery: always silent.
        return NotificationDecision(
            kind = NotificationActionKind.SILENT_PROGRESS_UPDATE,
            shouldAlert = false,
            removeOngoing = false,
        )
    }

    fun reset() {
        alertedInterventions.clear()
        alertedCompletions.clear()
    }
}

/**
 * Manages ongoing foreground-service progress notifications, Android 16
 * Notification.ProgressStyle Live Updates, and completion/intervention alerts.
 */
class SessionNotificationController(
    private val appContext: Context,
    private val diagnosticLog: DiagnosticLog,
) {
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val policyTracker = NotificationPolicyTracker()

    private val _deliveryStatus = MutableStateFlow(refreshCapabilities())
    val deliveryStatus: StateFlow<NotificationDeliveryStatus> = _deliveryStatus.asStateFlow()

    init {
        ensureChannels()
    }

    fun ensureChannels() {
        // Progress channel: IMPORTANCE_DEFAULT satisfies Android 16 Live Update promotion
        // (must not be IMPORTANCE_MIN), while disabling sound/vibration keeps every progress
        // and automatic-recovery update 100% silent.
        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS,
            appContext.getString(R.string.channel_progress_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = appContext.getString(R.string.channel_progress_desc)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
        }

        // Alert channel: ONLY used for session completion and required user intervention.
        val alertChannel = NotificationChannel(
            CHANNEL_ALERTS,
            appContext.getString(R.string.channel_alerts_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = appContext.getString(R.string.channel_alerts_desc)
            enableVibration(true)
        }

        notificationManager.createNotificationChannel(progressChannel)
        notificationManager.createNotificationChannel(alertChannel)
    }

    fun hasNotificationPermission(): Boolean {
        val runtimeGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        return runtimeGranted && notificationManager.areNotificationsEnabled()
    }

    fun refreshCapabilities(): NotificationDeliveryStatus {
        val permitted = hasNotificationPermission()
        val api36 = Build.VERSION.SDK_INT >= 36
        val promotedAllowed = if (api36) {
            try {
                notificationManager.canPostPromotedNotifications()
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val current = _deliveryStatus?.value ?: NotificationDeliveryStatus()
        val updated = current.copy(
            notificationsPermitted = permitted,
            android16LiveUpdatesSupported = api36,
            promotedNotificationsPermitted = promotedAllowed,
        )
        _deliveryStatus?.value = updated
        return updated
    }

    /**
     * Build the initial silent ongoing notification required immediately for
     * [android.app.Service.startForeground].
     */
    fun buildInitialOngoingNotification(sessionId: String, targetFrames: Int, isSimulated: Boolean): Notification {
        val initialSnapshot = SessionSnapshot(
            sessionId = sessionId,
            sessionState = "INITIALIZING",
            engineState = "UNKNOWN",
            targetFrames = targetFrames,
            finalizedFrames = 0,
            isSimulated = isSimulated,
        )
        return buildOngoingNotification(initialSnapshot)
    }

    /**
     * Project an engine snapshot onto Android notifications following Diagram 13.
     * Never falsely reports delivery if POST_NOTIFICATIONS is denied.
     */
    @SuppressLint("MissingPermission")
    fun handleSnapshot(snapshot: SessionSnapshot): NotificationDecision {
        val decision = policyTracker.evaluate(snapshot)
        val caps = refreshCapabilities()

        when (decision.kind) {
            NotificationActionKind.NONE -> Unit

            NotificationActionKind.SILENT_PROGRESS_UPDATE -> {
                val notification = buildOngoingNotification(snapshot)
                val promotable = checkPromotable(notification)
                if (caps.notificationsPermitted) {
                    notificationManager.notify(ONGOING_NOTIFICATION_ID, notification)
                    updateDelivery(
                        caps,
                        promotable = promotable,
                        delivered = true,
                        note = if (promotable && caps.promotedNotificationsPermitted) {
                            "Silent ProgressStyle Live Update posted"
                        } else {
                            "Silent standard ongoing progress posted"
                        },
                    )
                } else {
                    updateDelivery(
                        caps,
                        promotable = promotable,
                        delivered = false,
                        note = "POST_NOTIFICATIONS denied; progress notification not delivered",
                    )
                }
            }

            NotificationActionKind.INTERVENTION_ALERT_AND_ONGOING -> {
                val ongoing = buildOngoingNotification(snapshot)
                val promotable = checkPromotable(ongoing)
                if (caps.notificationsPermitted) {
                    notificationManager.notify(ONGOING_NOTIFICATION_ID, ongoing)
                    if (decision.shouldAlert) {
                        val alert = buildInterventionAlertNotification(snapshot)
                        notificationManager.notify(ALERT_NOTIFICATION_ID, alert)
                        diagnosticLog.warn(TAG, "Posted intervention alert (${decision.interventionKey})")
                    }
                    updateDelivery(
                        caps,
                        promotable = promotable,
                        delivered = true,
                        note = if (decision.shouldAlert) "Intervention alert delivered once" else "Intervention state updated silently",
                    )
                } else {
                    updateDelivery(
                        caps,
                        promotable = promotable,
                        delivered = false,
                        note = "POST_NOTIFICATIONS denied; intervention alert could not be delivered",
                    )
                }
            }

            NotificationActionKind.COMPLETION_ALERT_REMOVE_ONGOING -> {
                notificationManager.cancel(ONGOING_NOTIFICATION_ID)
                if (caps.notificationsPermitted && decision.shouldAlert) {
                    val alert = buildCompletionAlertNotification(snapshot)
                    notificationManager.notify(ALERT_NOTIFICATION_ID, alert)
                    diagnosticLog.info(TAG, "Posted completion alert for session ${snapshot.sessionId}")
                    updateDelivery(
                        caps,
                        promotable = false,
                        delivered = true,
                        note = "Session completion alert delivered",
                    )
                } else if (!caps.notificationsPermitted) {
                    updateDelivery(
                        caps,
                        promotable = false,
                        delivered = false,
                        note = "POST_NOTIFICATIONS denied; completion alert not delivered",
                    )
                }
            }

            NotificationActionKind.SILENT_TERMINATION_REMOVE_ONGOING -> {
                notificationManager.cancel(ONGOING_NOTIFICATION_ID)
                notificationManager.cancel(ALERT_NOTIFICATION_ID)
                updateDelivery(
                    caps,
                    promotable = false,
                    delivered = false,
                    note = "Session terminated silently; ongoing notification removed",
                )
            }
        }
        return decision
    }

    fun clearOngoing() {
        notificationManager.cancel(ONGOING_NOTIFICATION_ID)
    }

    fun buildOngoingNotification(snapshot: SessionSnapshot): Notification {
        val target = maxOf(1, snapshot.targetFrames)
        val finalized = snapshot.finalizedFrames.coerceIn(0, target)
        val statusLabel = formatStatusLabel(snapshot)
        val simPrefix = if (snapshot.isSimulated) "[SIM] " else ""
        val title = "${simPrefix}Reticle · $statusLabel"
        val countsText = "ACK ${snapshot.acknowledged} · FAIL ${snapshot.failed} · AMB ${snapshot.ambiguous}"
        val timeText = formatTimingSummary(snapshot)
        val contentText = buildString {
            append("$finalized/$target frames · $countsText")
            if (timeText != null) {
                append(" · $timeText")
            }
        }

        val contentIntent = createOpenUiPendingIntent(snapshot.sessionId, requestCode = 100)

        if (Build.VERSION.SDK_INT >= 36) {
            return buildAndroid16ProgressNotification(
                snapshot = snapshot,
                title = title,
                contentText = contentText,
                finalized = finalized,
                target = target,
                contentIntent = contentIntent,
            )
        }

        val builder = NotificationCompat.Builder(appContext, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_reticle_notification)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setProgress(target, finalized, snapshot.sessionState == "INITIALIZING")
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent)

        if (snapshot.isAwaitingUser) {
            builder.addAction(
                0,
                "Reconnect",
                createReconnectUiPendingIntent(snapshot.sessionId),
            )
            builder.addAction(
                0,
                "Terminate",
                createServiceActionPendingIntent(
                    CaptureForegroundService.ACTION_USER_TERMINATE,
                    snapshot.sessionId,
                    requestCode = 202,
                ),
            )
        } else {
            builder.addAction(
                0,
                "Stop",
                createServiceActionPendingIntent(
                    CaptureForegroundService.ACTION_STOP_SESSION,
                    snapshot.sessionId,
                    requestCode = 201,
                ),
            )
        }
        return builder.build()
    }

    @Suppress("NewApi")
    private fun buildAndroid16ProgressNotification(
        snapshot: SessionSnapshot,
        title: String,
        contentText: String,
        finalized: Int,
        target: Int,
        contentIntent: PendingIntent,
    ): Notification {
        val progressStyle = Notification.ProgressStyle()
            .addProgressSegment(Notification.ProgressStyle.Segment(target))
            .setProgress(finalized)
            .setProgressIndeterminate(snapshot.sessionState == "INITIALIZING")

        val shortChip = when {
            snapshot.isAwaitingUser -> "Action"
            snapshot.isRecovering -> "Recov"
            else -> "$finalized/$target"
        }

        val extras = Bundle().apply {
            // Request Android 16 promoted ongoing Live Update only for active user-initiated sessions.
            if (!snapshot.isTerminal) {
                putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
            }
        }

        val builder = Notification.Builder(appContext, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_reticle_notification)
            .setContentTitle(title)
            .setContentText(contentText)
            .setStyle(progressStyle)
            .setShortCriticalText(shortChip)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentIntent)
            .addExtras(extras)

        if (snapshot.isAwaitingUser) {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "Reconnect",
                    createReconnectUiPendingIntent(snapshot.sessionId),
                ).build(),
            )
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "Terminate",
                    createServiceActionPendingIntent(
                        CaptureForegroundService.ACTION_USER_TERMINATE,
                        snapshot.sessionId,
                        requestCode = 202,
                    ),
                ).build(),
            )
        } else {
            builder.addAction(
                Notification.Action.Builder(
                    null,
                    "Stop",
                    createServiceActionPendingIntent(
                        CaptureForegroundService.ACTION_STOP_SESSION,
                        snapshot.sessionId,
                        requestCode = 201,
                    ),
                ).build(),
            )
        }
        return builder.build()
    }

    private fun buildInterventionAlertNotification(snapshot: SessionSnapshot): Notification {
        val reason = snapshot.intervention?.reason ?: snapshot.lastError ?: "Camera requires attention"
        val criticalPrefix = if (snapshot.intervention?.critical == true) "Critical: " else ""
        val body = "$criticalPrefix$reason (${snapshot.finalizedFrames}/${snapshot.targetFrames} finalized)"

        return NotificationCompat.Builder(appContext, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_reticle_notification)
            .setContentTitle("Reticle: User decision required")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(createOpenUiPendingIntent(snapshot.sessionId, requestCode = 101))
            .addAction(0, "Reconnect", createReconnectUiPendingIntent(snapshot.sessionId))
            .addAction(
                0,
                "Terminate",
                createServiceActionPendingIntent(
                    CaptureForegroundService.ACTION_USER_TERMINATE,
                    snapshot.sessionId,
                    requestCode = 204,
                ),
            )
            .build()
    }

    private fun buildCompletionAlertNotification(snapshot: SessionSnapshot): Notification {
        val summary = snapshot.summary
        val ack = summary?.acknowledged ?: snapshot.acknowledged
        val fail = summary?.failed ?: snapshot.failed
        val amb = summary?.ambiguous ?: snapshot.ambiguous
        val finalized = summary?.finalizedFrames ?: snapshot.finalizedFrames
        val target = summary?.targetFrames ?: snapshot.targetFrames
        val body = "Completed $finalized/$target frames · ACK $ack · FAIL $fail · AMB $amb"

        return NotificationCompat.Builder(appContext, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_reticle_notification)
            .setContentTitle("Reticle: Capture session complete")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(createOpenUiPendingIntent(snapshot.sessionId, requestCode = 102))
            .build()
    }

    private fun checkPromotable(notification: Notification): Boolean {
        return if (Build.VERSION.SDK_INT >= 36) {
            try {
                notification.hasPromotableCharacteristics()
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
    }

    private fun updateDelivery(
        caps: NotificationDeliveryStatus,
        promotable: Boolean,
        delivered: Boolean,
        note: String,
    ) {
        _deliveryStatus.value = caps.copy(
            lastNotificationPromotable = promotable,
            lastNotificationDelivered = delivered,
            lastDeliveryNote = note,
        )
    }

    private fun createOpenUiPendingIntent(sessionId: String, requestCode: Int): PendingIntent {
        val intent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(CaptureForegroundService.EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getActivity(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createReconnectUiPendingIntent(sessionId: String): PendingIntent {
        // Legitimate user-visible Activity flow so Android Wi-Fi approval consent can be shown.
        val intent = Intent(appContext, MainActivity::class.java).apply {
            action = ACTION_OPEN_RECONNECT_FLOW
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(CaptureForegroundService.EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getActivity(
            appContext,
            203,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createServiceActionPendingIntent(
        action: String,
        sessionId: String,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(appContext, CaptureForegroundService::class.java).apply {
            this.action = action
            putExtra(CaptureForegroundService.EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getService(
            appContext,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun formatStatusLabel(snapshot: SessionSnapshot): String = when {
        snapshot.isAwaitingUser -> "Intervention required"
        snapshot.isRecovering -> {
            val attempt = snapshot.currentRecoveryAttempt.coerceIn(1, 3)
            "Recovering ($attempt/3)"
        }
        snapshot.sessionState == "INITIALIZING" -> "Initializing"
        snapshot.engineState == "CAPTURING" -> "Capturing ${snapshot.currentFrameId ?: ""}".trim()
        snapshot.engineState == "WAITING_READY" -> "Waiting for camera"
        else -> "Running"
    }

    private fun formatTimingSummary(snapshot: SessionSnapshot): String? {
        val remaining = snapshot.estimatedRemainingSeconds
        if (remaining != null && remaining > 0.5) {
            return "ETA ${formatDuration(remaining)}"
        }
        if (snapshot.elapsedSeconds >= 1.0) {
            return "Elapsed ${formatDuration(snapshot.elapsedSeconds)}"
        }
        return null
    }

    private fun formatDuration(seconds: Double): String {
        val total = seconds.roundToInt().coerceAtLeast(0)
        val hours = total / 3600
        val mins = (total % 3600) / 60
        val secs = total % 60
        return when {
            hours > 0 -> "${hours}h ${mins}m"
            mins > 0 -> "${mins}m ${secs}s"
            else -> "${secs}s"
        }
    }

    companion object {
        private const val TAG = "Notifications"
        const val CHANNEL_PROGRESS = "reticle_capture_progress"
        const val CHANNEL_ALERTS = "reticle_capture_alerts"
        const val ONGOING_NOTIFICATION_ID = 1001
        const val ALERT_NOTIFICATION_ID = 1002
        const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
        const val ACTION_OPEN_RECONNECT_FLOW = "com.reticle.app.action.OPEN_RECONNECT_FLOW"
    }
}
