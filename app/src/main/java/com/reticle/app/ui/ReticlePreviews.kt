package com.reticle.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.InterruptedSessionProjection
import com.reticle.app.model.ResumeChecksProjection
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.ThemeMode
import com.reticle.app.ui.screens.AppearanceScreen
import com.reticle.app.ui.screens.ConnectingScreen
import com.reticle.app.ui.screens.ConnectionFailedScreen
import com.reticle.app.ui.screens.CustomAccentScreen
import com.reticle.app.ui.screens.DiscardConfirmationScreen
import com.reticle.app.ui.screens.InterruptedSessionScreen
import com.reticle.app.ui.screens.ManualWifiScreen
import com.reticle.app.ui.screens.OpeningOverlay
import com.reticle.app.ui.screens.PairCameraScreen
import com.reticle.app.ui.screens.PermissionNeededScreen
import com.reticle.app.ui.screens.ResumeChecksScreen
import com.reticle.app.ui.screens.ScanQrScreen
import com.reticle.app.ui.screens.SessionScreen
import com.reticle.app.ui.screens.SessionScreenUiState
import com.reticle.app.ui.screens.SettingsScreen
import com.reticle.app.ui.theme.ReticleTheme

private val LightPrefs = AppearancePreferences(themeMode = ThemeMode.LIGHT, accentMode = AccentMode.DEFAULT)
private val DarkPrefs = AppearancePreferences(themeMode = ThemeMode.DARK, accentMode = AccentMode.DEFAULT)

private val FixtureInterrupted = InterruptedSessionProjection(
    sessionId = "S-preview-3b",
    expectedUdn = "uuid:000000001000-1010-8000-9E50D15C5474",
    cameraLabel = "α7 II",
    targetFrames = 120,
    acknowledged = 36,
    failed = 1,
    ambiguous = 1,
    mode = CaptureMode.INTERVAL,
    intervalSeconds = 5.0,
)

@Composable
internal fun PreviewSessionHost(
    state: SessionScreenUiState,
    prefs: AppearancePreferences = LightPrefs,
) {
    ReticleTheme(preferences = prefs) {
        SessionScreen(
            state = if (state.isTerminalVisible) state.copy(detailsExpanded = true) else state,
            onOpenPairing = {},
            onToggleCameraMenu = {},
            onDismissCameraMenu = {},
            onToggleRawConfirmed = {},
            onDisconnectCamera = {},
            onOpenSettings = {},
            onToggleDetails = {},
            onSelectMode = { _, _ -> },
            onFramesCommitted = {},
            onIntervalTenthsCommitted = {},
            onStartCapture = {},
            onStopCapture = {},
            onResetFinished = {},
            onTriggerManualImmediateShot = {},
            onAuthorizeReconnect = {},
            onAuthorizeTerminate = {},
        )
    }
}

@Preview(name = "01 · Opening", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview01Opening() {
    ReticleTheme(preferences = LightPrefs) {
        OpeningOverlay(onFinished = {}, staticPreview = true)
    }
}

@Preview(name = "02 · Pair camera", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview02PairCamera() {
    ReticleTheme(preferences = LightPrefs) {
        PairCameraScreen(onBack = {}, onSelectQr = {}, onSelectManual = {})
    }
}

@Preview(name = "03 · Scan QR", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview03ScanQr() {
    ReticleTheme(preferences = LightPrefs) {
        ScanQrScreen(
            errorMessage = null,
            scannerStatusHint = null,
            onBack = {},
            onLaunchScanner = {},
            onEnterManually = {},
        )
    }
}

@Preview(name = "04 · Manual Wi-Fi", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview04ManualWifi() {
    ReticleTheme(preferences = LightPrefs) {
        ManualWifiScreen(
            ssid = "DIRECT-fEE0:ILCE-7M2",
            password = "••••••••",
            validationError = null,
            onSsidChange = {},
            onPasswordChange = {},
            onConnect = {},
            onBack = {},
        )
    }
}

@Preview(name = "05 · Permission needed", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview05PermissionNeeded() {
    ReticleTheme(preferences = LightPrefs) {
        PermissionNeededScreen(
            title = "Camera access",
            explanation = "Allow camera access to scan your α7 II QR code, or enter Wi-Fi details manually.",
            allowLabel = "Allow camera",
            permanentlyDenied = false,
            secondaryLabel = "Enter manually",
            onAllowOrSettings = {},
            onSecondary = {},
            onBack = {},
        )
    }
}

@Preview(name = "06 · Connecting", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview06Connecting() {
    ReticleTheme(preferences = LightPrefs) {
        ConnectingScreen(onCancel = {}, onBack = {})
    }
}

@Preview(name = "07 · Connection failed", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview07ConnectionFailed() {
    ReticleTheme(preferences = LightPrefs) {
        ConnectionFailedScreen(onRetry = {}, onPairCamera = {}, onBack = {})
    }
}

@Preview(name = "08 · Disconnected", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview08Disconnected() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = false,
            isNetworkInterrupted = false,
            isCameraReady = false,
            configuredFrames = 120,
            configuredIntervalTenths = 50,
        ),
    )
}

@Preview(name = "09 · Camera menu", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview09CameraMenu() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            cameraReadinessLabel = "Ready",
            rawConfirmed = false,
            cameraMenuOpen = true,
        ),
    )
}

@Preview(name = "10 · RAW confirmed", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview10RawConfirmed() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            cameraReadinessLabel = "Ready",
            rawConfirmed = true,
            cameraMenuOpen = true,
        ),
    )
}

@Preview(name = "11 · Ready", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview11Ready() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            cameraReadinessLabel = "Ready",
            rawConfirmed = true,
        ),
    )
}

@Preview(name = "12 · Frames wheel", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview12FramesWheel() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            cameraReadinessLabel = "Ready",
            rawConfirmed = true,
            configuredFrames = 120,
            configuredIntervalTenths = 50,
            previewActiveWheelId = "frames",
        ),
    )
}

@Preview(name = "13 · Interval wheel", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview13IntervalWheel() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            cameraReadinessLabel = "Ready",
            rawConfirmed = true,
            configuredFrames = 120,
            configuredIntervalTenths = 50,
            previewActiveWheelId = "interval",
        ),
    )
}

@Preview(name = "14 · Immediate mode", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview14ImmediateMode() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            cameraReadinessLabel = "Ready",
            rawConfirmed = true,
            mode = CaptureMode.IMMEDIATE,
            autoRefillImmediate = true,
            configuredFrames = 120,
            configuredIntervalTenths = 50,
        ),
    )
}

@Preview(name = "15 · Session details", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview15SessionDetails() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.ACTIVE,
            session = SessionSnapshot(
                sessionId = "S-prev-15",
                sessionState = "RUNNING",
                engineState = "IDLE",
                mode = CaptureMode.INTERVAL,
                intervalSeconds = 5.0,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 36,
                failed = 1,
                ambiguous = 1,
                elapsedSeconds = 192.0,
                estimatedRemainingSeconds = 410.0,
            ),
            detailsExpanded = true,
            previewDialPhaseOverride = 0.28f,
            previewDialStatusOverride = "3.6s",
        ),
    )
}

@Preview(name = "16 · Capturing", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview16Capturing() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.ACTIVE,
            session = SessionSnapshot(
                sessionId = "S-prev-16",
                sessionState = "RUNNING",
                engineState = "IDLE",
                mode = CaptureMode.INTERVAL,
                intervalSeconds = 5.0,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 38,
            ),
            previewDialPhaseOverride = 0.28f,
            previewDialStatusOverride = "3.6s",
        ),
    )
}

@Preview(name = "17 · Waiting for camera", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview17WaitingForCamera() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.ACTIVE,
            session = SessionSnapshot(
                sessionId = "S-prev-17",
                sessionState = "RUNNING",
                engineState = "WAITING_READY",
                mode = CaptureMode.INTERVAL,
                intervalSeconds = 5.0,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 38,
            ),
            previewDialPhaseOverride = 1.0f,
            previewDialStatusOverride = "0.0s · Waiting",
        ),
    )
}

@Preview(name = "18 · Stopping", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview18Stopping() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.STOPPING,
            session = SessionSnapshot(
                sessionId = "S-prev-18",
                sessionState = "RUNNING",
                engineState = "CAPTURING",
                mode = CaptureMode.INTERVAL,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 38,
            ),
            previewDialPhaseOverride = 0.50f,
        ),
    )
}

@Preview(name = "19 · Stopped", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview19Stopped() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.STOPPED,
            session = SessionSnapshot(
                sessionId = "S-prev-19",
                sessionState = "TERMINATED",
                engineState = "IDLE",
                mode = CaptureMode.INTERVAL,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 38,
            ),
            previewDialPhaseOverride = 0f,
        ),
    )
}

@Preview(name = "20 · Complete", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview20Complete() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.STOPPED,
            session = SessionSnapshot(
                sessionId = "S-prev-20",
                sessionState = "COMPLETED",
                engineState = "IDLE",
                mode = CaptureMode.INTERVAL,
                targetFrames = 120,
                finalizedFrames = 120,
                acknowledged = 118,
                failed = 1,
                ambiguous = 1,
            ),
            previewDialPhaseOverride = 0f,
        ),
    )
}

@Preview(name = "21 · Network interrupted", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview21NetworkInterrupted() {
    PreviewSessionHost(
        SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = true,
            isCameraReady = false,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = false,
            serviceState = ForegroundServiceState.ACTIVE,
            session = SessionSnapshot(
                sessionId = "S-prev-21",
                sessionState = "RUNNING",
                engineState = "RECOVERING",
                recoveryState = "RECOVERING",
                mode = CaptureMode.INTERVAL,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 38,
            ),
            previewDialPhaseOverride = 0f,
        ),
    )
}

@Preview(name = "22 · Interrupted session (3B fixture)", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview22InterruptedSession() {
    ReticleTheme(preferences = LightPrefs) {
        InterruptedSessionScreen(
            projection = FixtureInterrupted,
            onReviewSession = {},
            onDiscardSession = {},
            onBack = {},
        )
    }
}

@Preview(name = "23 · Resume checks (3B fixture)", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview23ResumeChecks() {
    ReticleTheme(preferences = LightPrefs) {
        ResumeChecksScreen(
            projection = FixtureInterrupted,
            checks = ResumeChecksProjection(
                sameCameraVerified = true,
                cameraReady = true,
                rawConfirmed = false,
                cameraMenuLabel = "α7 II",
            ),
            onOpenCameraMenu = {},
            onContinueRemaining = {},
            onBack = {},
        )
    }
}

@Preview(name = "24 · Discard confirmation (3B fixture)", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview24DiscardConfirmation() {
    ReticleTheme(preferences = LightPrefs) {
        DiscardConfirmationScreen(
            projection = FixtureInterrupted,
            onConfirmDiscard = {},
            onCancel = {},
        )
    }
}

@Preview(name = "25 · Settings", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview25Settings() {
    ReticleTheme(preferences = LightPrefs) {
        SettingsScreen(
            preferences = LightPrefs,
            onOpenAppearance = {},
            onToggleMotion = {},
            onToggleHaptics = {},
            onBack = {},
            showDebugFooter = false,
        )
    }
}

@Preview(name = "26 · Appearance", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview26Appearance() {
    ReticleTheme(preferences = LightPrefs) {
        AppearanceScreen(
            preferences = LightPrefs,
            onSelectTheme = {},
            onSelectAccentMode = {},
            onOpenCustomAccent = {},
            onBack = {},
        )
    }
}

@Preview(name = "27 · Custom accent", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview27CustomAccent() {
    ReticleTheme(preferences = LightPrefs) {
        CustomAccentScreen(
            initialColorArgb = AppearancePreferences.DEFAULT_ACCENT_ARGB,
            onApply = {},
            onCancel = {},
        )
    }
}

@Preview(name = "28 · Dark capture", widthDp = 360, heightDp = 720, showBackground = true)
@Composable
fun Preview28DarkCapture() {
    PreviewSessionHost(
        state = SessionScreenUiState(
            isConnected = true,
            isNetworkInterrupted = false,
            isCameraReady = true,
            wifiSsid = "DIRECT-fEE0:ILCE-7M2",
            rawConfirmed = true,
            serviceState = ForegroundServiceState.ACTIVE,
            session = SessionSnapshot(
                sessionId = "S-prev-28",
                sessionState = "RUNNING",
                engineState = "IDLE",
                mode = CaptureMode.INTERVAL,
                intervalSeconds = 5.0,
                targetFrames = 120,
                finalizedFrames = 38,
                acknowledged = 38,
            ),
            previewDialPhaseOverride = 0.28f,
            previewDialStatusOverride = "3.6s",
        ),
        prefs = DarkPrefs,
    )
}
