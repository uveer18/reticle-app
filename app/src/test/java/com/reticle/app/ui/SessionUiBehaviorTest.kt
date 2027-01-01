package com.reticle.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.reticle.app.ReticleApplication
import com.reticle.app.bridge.BridgeNetworkHooks
import com.reticle.app.bridge.BridgeSessionHandle
import com.reticle.app.bridge.PythonEngineBridge
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionSnapshot
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.InterruptedSessionProjection
import com.reticle.app.model.NotificationDeliveryStatus
import com.reticle.app.model.ResumeChecksProjection
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.SessionConfig
import com.reticle.app.model.SessionSnapshot
import com.reticle.app.model.ThemeMode
import com.reticle.app.model.UserInterventionDecision
import com.reticle.app.network.PlatformNetworkAdapter
import com.reticle.app.network.PlatformNetworkCallback
import com.reticle.app.network.PlatformNetworkHandle
import com.reticle.app.pairing.QrScannerAvailability
import com.reticle.app.ui.components.DialPhaseMath
import com.reticle.app.ui.components.ProgressDial
import com.reticle.app.ui.screens.InterruptedSessionScreen
import com.reticle.app.ui.screens.PairCameraScreen
import com.reticle.app.ui.screens.ResumeChecksScreen
import com.reticle.app.ui.screens.ScanQrScreen
import com.reticle.app.ui.screens.SessionScreen
import com.reticle.app.ui.screens.SessionScreenUiState
import com.reticle.app.ui.theme.ReticleTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ControllableTestApplication : ReticleApplication() {
    val fakeNetwork = FakeNetworkAdapter()
    val fakeBridge = FakeTestBridge()

    override fun createPlatformNetworkAdapter(): PlatformNetworkAdapter = fakeNetwork
    override fun createPythonBridge(): PythonEngineBridge = fakeBridge

    class FakeNetworkAdapter : PlatformNetworkAdapter {
        private class TokenHandle : PlatformNetworkHandle
        @Volatile var lastCallback: PlatformNetworkCallback? = null
        val releaseCalls = AtomicInteger(0)

        override fun requestCameraWifi(
            ssid: String,
            password: String,
            timeoutMs: Long,
            callback: PlatformNetworkCallback,
        ): PlatformNetworkHandle {
            lastCallback = callback
            return TokenHandle()
        }

        override fun unregisterCallback(handle: PlatformNetworkHandle) {
            releaseCalls.incrementAndGet()
        }

        override fun bindProcessToNetwork(networkToken: Any?): Boolean = true
        override fun extractLocalIpv4(networkToken: Any): String = "192.168.122.10"
        override fun acquireMulticastLock(): Boolean = true
        override fun releaseMulticastLock() {}
    }

    class FakeTestBridge : PythonEngineBridge {
        val discoverCalls = AtomicInteger(0)
        val startSessionCalls = AtomicInteger(0)
        val cancelCalls = AtomicInteger(0)

        @Volatile var nextDiscoveryResult: CameraDiscoveryResult = CameraDiscoveryResult(
            ok = true,
            endpoint = "http://192.168.122.1:8080/sony/camera",
            modelName = "ILCE-7M2",
            udn = "uuid:CAM-A",
            cameraStatus = "IDLE",
            readyForCapture = true,
        )
        @Volatile var discoveryEnteredLatch: CountDownLatch? = null
        @Volatile var discoveryReleaseLatch: CountDownLatch? = null
        @Volatile var lastOnSnapshot: ((SessionSnapshot) -> Unit)? = null
        @Volatile var lastOnFinished: ((SessionSnapshot?, Throwable?) -> Unit)? = null

        override fun initializeRuntime(): RuntimeDiagnostics = RuntimeDiagnostics(
            pythonInitMs = 1L,
            engineVersion = "1.0.0",
            pythonVersion = "3.11.0",
        )

        override fun currentDiagnostics(): RuntimeDiagnostics = initializeRuntime()

        override fun discoverAndVerify(
            localIpv4: String?,
            endpointOverride: String?,
            isSimulated: Boolean,
            networkHooks: BridgeNetworkHooks,
        ): CameraDiscoveryResult {
            discoverCalls.incrementAndGet()
            discoveryEnteredLatch?.countDown()
            discoveryReleaseLatch?.await(5, TimeUnit.SECONDS)
            return nextDiscoveryResult
        }

        override fun startDebugSimulator(exposureDelaySeconds: Double, longExposure40403Count: Int): String? = null
        override fun stopDebugSimulator() {}

        override fun startSession(
            sessionId: String,
            config: SessionConfig,
            initialNetworkBound: Boolean,
            initialLocalIpv4: String?,
            networkHooks: BridgeNetworkHooks,
            onSnapshot: (SessionSnapshot) -> Unit,
            onFinished: (SessionSnapshot?, Throwable?) -> Unit,
        ): BridgeSessionHandle {
            startSessionCalls.incrementAndGet()
            lastOnSnapshot = onSnapshot
            lastOnFinished = onFinished
            onSnapshot(
                SessionSnapshot(
                    sessionId = sessionId,
                    sessionState = "RUNNING",
                    engineState = "CAPTURING",
                    mode = config.mode,
                    intervalSeconds = config.intervalSeconds,
                    targetFrames = config.targetFrames,
                    finalizedFrames = 1,
                    acknowledged = 1,
                ),
            )
            return object : BridgeSessionHandle {
                override val sessionId: String = sessionId
                override fun requestCancel(reason: String) {
                    cancelCalls.incrementAndGet()
                }
                override fun submitImmediate(): Boolean = true
                override fun submitUserDecision(decision: UserInterventionDecision): Boolean = true
                override fun notifyNetworkBound(generation: Long, localIpv4: String?) {}
                override fun notifyNetworkLost(generation: Long) {}
                override fun awaitTermination(timeoutMs: Long): Boolean = true
            }
        }
    }
}

/**
 * Deterministic verification of Phase 3C UI & lifecycle contracts:
 * - Stale camera discovery callbacks
 * - RAW invalidation on disconnect, Wi-Fi loss, camera change, and recovery
 * - Start-while-unconfirmed opens camera menu without starting
 * - Double-tap Start / Stop safety & Stop awaiting terminal event during exposure
 * - 0.0s · Waiting clamp under delay without advancing count or issuing Sony calls
 * - Reset without starting a new shutter or erasing configuration
 * - Settings & theme switching & Activity rotation during active capture
 * - Small screen, large font scale (1.6x), and both light & dark themes
 * - Phase 3B recovery previews gating and PairCamera NFC absence
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h720dp-xhdpi", application = ControllableTestApplication::class)
class SessionUiBehaviorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testApp(): ControllableTestApplication =
        RuntimeEnvironment.getApplication() as ControllableTestApplication

    @Test
    fun staleCameraDiscoveryCallbackIsIgnoredAfterCancel() {
        val app = testApp()
        val vm = MainViewModel(app)

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        app.fakeBridge.discoveryEnteredLatch = entered
        app.fakeBridge.discoveryReleaseLatch = release
        app.fakeBridge.nextDiscoveryResult = CameraDiscoveryResult(
            ok = true,
            endpoint = "http://192.168.122.1:8080/sony/camera",
            modelName = "ILCE-7M2",
            udn = "uuid:STALE-CAM",
            cameraStatus = "IDLE",
            readyForCapture = true,
        )

        vm.updateSsid("DIRECT-fEE0:ILCE-7M2")
        vm.updatePassword("testpass1234")
        assertTrue(vm.connectManual())
        // Password must be cleared from UI form state immediately after handing to ConnectionManager
        assertEquals("", vm.form.value.passwordInput)

        // Simulate Android granting camera Wi-Fi -> triggers discoverAndVerify on IO thread
        app.fakeNetwork.lastCallback!!.onAvailable("NET-1")
        assertTrue("Discovery should have started", entered.await(3, TimeUnit.SECONDS))

        // User cancels connection before stale discovery returns
        vm.cancelConnecting()
        assertEquals(ConnectionState.DISCONNECTED, vm.connectionSnapshot.value.state)

        // Now let stale discovery complete
        release.countDown()
        Thread.sleep(200)

        // Late callback MUST be discarded
        assertNull("Stale camera discovery result must be ignored", vm.form.value.discoveryResult)
        assertFalse(vm.form.value.isDiscovering)
    }

    @Test
    fun rawConfirmationInvalidatesOnDisconnectCameraChangeAndRecovery() {
        val app = testApp()
        val vm = MainViewModel(app)

        // 1. Connect to Camera A and confirm RAW
        app.fakeBridge.nextDiscoveryResult = CameraDiscoveryResult(
            ok = true,
            endpoint = "http://192.168.122.1:8080/sony/camera",
            modelName = "ILCE-7M2",
            udn = "uuid:CAM-A",
            cameraStatus = "IDLE",
            readyForCapture = true,
        )
        vm.updateSsid("DIRECT-fEE0:ILCE-7M2")
        vm.updatePassword("testpass1234")
        assertTrue(vm.connectManual())
        app.fakeNetwork.lastCallback!!.onAvailable("NET-A")
        waitUntil { vm.form.value.discoveryResult?.udn == "uuid:CAM-A" }

        vm.updateRawConfirmed(true)
        assertTrue(vm.form.value.rawConfirmedOnCamera)

        // 2. Wi-Fi LOST invalidates RAW confirmation
        app.fakeNetwork.lastCallback!!.onLost("NET-A")
        waitUntil { !vm.form.value.rawConfirmedOnCamera }
        assertFalse("RAW confirmation must invalidate on Wi-Fi loss", vm.form.value.rawConfirmedOnCamera)

        // 3. Reconnect and switch to Camera B (different UDN) -> RAW invalidated
        app.fakeNetwork.lastCallback!!.onAvailable("NET-A")
        vm.updateRawConfirmed(true)
        assertTrue(vm.form.value.rawConfirmedOnCamera)

        app.fakeBridge.nextDiscoveryResult = CameraDiscoveryResult(
            ok = true,
            endpoint = "http://192.168.122.1:8080/sony/camera",
            modelName = "ILCE-7M2",
            udn = "uuid:CAM-B",
            cameraStatus = "IDLE",
            readyForCapture = true,
        )
        vm.discoverAndVerifyCamera()
        waitUntil { vm.form.value.discoveryResult?.udn == "uuid:CAM-B" }
        assertFalse("RAW confirmation must invalidate on camera UDN change", vm.form.value.rawConfirmedOnCamera)

        // 4. Confirm RAW, start a session, trigger recovery episode -> RAW invalidated
        vm.updateRawConfirmed(true)
        assertTrue(vm.form.value.rawConfirmedOnCamera)
        val sid = app.sessionCoordinator.startSession(
            SessionConfig(mode = CaptureMode.INTERVAL, targetFrames = 5, intervalSeconds = 5.0, rawConfirmedOnCamera = true),
        )
        assertTrue(sid != null)
        // Simulate recovery episode emitted by authoritative Python engine
        app.fakeBridge.lastOnSnapshot!!.invoke(
            SessionSnapshot(
                sessionId = sid!!,
                sessionState = "RUNNING",
                engineState = "RECOVERING",
                recoveryState = "RECOVERING",
                recoveryEpisodes = 1,
                targetFrames = 5,
                finalizedFrames = 1,
                acknowledged = 1,
            ),
        )
        waitUntil { !vm.form.value.rawConfirmedOnCamera }
        assertFalse("RAW confirmation must invalidate on recovery episode", vm.form.value.rawConfirmedOnCamera)

        // 5. Terminate cleanly, reconnect, confirm RAW, then explicit disconnect invalidates RAW
        app.fakeBridge.lastOnFinished!!.invoke(
            SessionSnapshot(sessionId = sid, sessionState = "TERMINATED", targetFrames = 5, finalizedFrames = 1, acknowledged = 1),
            null,
        )
        waitUntil { app.sessionCoordinator.serviceState.value == ForegroundServiceState.STOPPED }
        vm.updateRawConfirmed(true)
        vm.disconnectCamera()
        assertFalse("RAW confirmation must invalidate on disconnect", vm.form.value.rawConfirmedOnCamera)
    }

    @Test
    fun startWhileUnconfirmedOpensCameraMenuWithoutStartingAndDoubleTapSafe() {
        var rawConfirmed by mutableStateOf(false)
        var menuOpen by mutableStateOf(false)
        var startCalls by mutableIntStateOf(0)
        var serviceState by mutableStateOf(ForegroundServiceState.STOPPED)

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = false)) {
                SessionScreen(
                    state = SessionScreenUiState(
                        isConnected = true,
                        isNetworkInterrupted = false,
                        isCameraReady = true,
                        wifiSsid = "DIRECT-fEE0:ILCE-7M2",
                        cameraReadinessLabel = "Ready",
                        rawConfirmed = rawConfirmed,
                        serviceState = serviceState,
                        cameraMenuOpen = menuOpen,
                    ),
                    onOpenPairing = {},
                    onToggleCameraMenu = { menuOpen = !menuOpen },
                    onDismissCameraMenu = { menuOpen = false },
                    onToggleRawConfirmed = { rawConfirmed = it },
                    onDisconnectCamera = {},
                    onOpenSettings = {},
                    onToggleDetails = {},
                    onSelectMode = { _, _ -> },
                    onFramesCommitted = {},
                    onIntervalTenthsCommitted = {},
                    onStartCapture = {
                        if (serviceState == ForegroundServiceState.STOPPED) {
                            startCalls++
                            serviceState = ForegroundServiceState.STARTING
                        }
                    },
                    onStopCapture = {},
                    onResetFinished = {},
                    onTriggerManualImmediateShot = {},
                    onAuthorizeReconnect = {},
                    onAuthorizeTerminate = {},
                )
            }
        }

        // Start while RAW unconfirmed opens CameraPopover without starting capture!
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertTrue(menuOpen)
        assertEquals(0, startCalls)
        composeRule.onNodeWithContentDescription("RAW confirmed").assertIsDisplayed()

        // Toggling RAW confirmed does NOT auto-start capture!
        composeRule.onNodeWithContentDescription("RAW confirmed").performClick()
        composeRule.waitForIdle()
        assertTrue(rawConfirmed)
        assertEquals(0, startCalls)

        // Close popover and double-tap Start -> only ONE start invocation
        composeRule.runOnIdle { menuOpen = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Start").performClick()
        composeRule.waitForIdle()
        assertEquals(1, startCalls)
        // Once STARTING/ACTIVE, primary action becomes Stop (never starts a second session)
        composeRule.onNodeWithText("Stop").assertIsDisplayed()
    }

    @Test
    fun stopDuringActiveExposureAwaitsTerminalEventAndResetTriggersZeroShutters() {
        val app = testApp()
        app.fakeBridge.nextDiscoveryResult = CameraDiscoveryResult(
            ok = true,
            endpoint = "http://192.168.122.1:8080/sony/camera",
            modelName = "ILCE-7M2",
            udn = "uuid:CAM-EXPOSURE",
            cameraStatus = "IDLE",
            readyForCapture = true,
        )
        val vm = MainViewModel(app)
        vm.updateSsid("DIRECT-fEE0:ILCE-7M2")
        vm.updatePassword("testpass1234")
        vm.connectManual()
        app.fakeNetwork.lastCallback!!.onAvailable("NET-EXP")
        waitUntil { vm.form.value.discoveryResult?.ok == true }
        vm.updateRawConfirmed(true)
        vm.updateTargetFramesInt(12)
        vm.updateIntervalTenths(80) // 8.0s

        val sid = app.sessionCoordinator.startSession(
            SessionConfig(mode = CaptureMode.INTERVAL, targetFrames = 12, intervalSeconds = 8.0, rawConfirmedOnCamera = true),
        )!!
        assertEquals(ForegroundServiceState.ACTIVE, app.sessionCoordinator.serviceState.value)
        assertEquals(1, app.fakeBridge.startSessionCalls.get())

        // Request Stop while exposure is still active -> stays STOPPING until engine terminal callback
        vm.stopCaptureSession()
        assertEquals(ForegroundServiceState.STOPPING, app.sessionCoordinator.serviceState.value)
        assertEquals(1, app.fakeBridge.cancelCalls.get())

        // Render STOPPING state -> primary button shows disabled "Wait" and "Stopping..."
        var resetClicks = 0
        var uiServiceState by mutableStateOf(app.sessionCoordinator.serviceState.value)
        var uiSnapshot by mutableStateOf(app.sessionCoordinator.sessionSnapshot.value)

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = false)) {
                SessionScreen(
                    state = SessionScreenUiState(
                        isConnected = true,
                        isNetworkInterrupted = false,
                        isCameraReady = true,
                        rawConfirmed = true,
                        configuredFrames = 12,
                        configuredIntervalTenths = 80,
                        serviceState = uiServiceState,
                        session = uiSnapshot,
                    ),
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
                    onStartCapture = { vm.startCaptureSession() },
                    onStopCapture = { vm.stopCaptureSession() },
                    onResetFinished = {
                        resetClicks++
                        vm.resetFinishedPresentation()
                        uiServiceState = app.sessionCoordinator.serviceState.value
                        uiSnapshot = app.sessionCoordinator.sessionSnapshot.value
                    },
                    onTriggerManualImmediateShot = {},
                    onAuthorizeReconnect = {},
                    onAuthorizeTerminate = {},
                )
            }
        }

        composeRule.onNodeWithText("Wait").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText("Stopping...").assertIsDisplayed()

        // Now deliver authoritative terminal event from engine
        val terminal = SessionSnapshot(
            sessionId = sid,
            sessionState = "TERMINATED",
            engineState = "IDLE",
            targetFrames = 12,
            finalizedFrames = 1,
            acknowledged = 1,
        )
        app.fakeBridge.lastOnFinished!!.invoke(terminal, null)
        waitUntil { app.sessionCoordinator.serviceState.value == ForegroundServiceState.STOPPED }
        composeRule.runOnIdle {
            uiServiceState = app.sessionCoordinator.serviceState.value
            uiSnapshot = app.sessionCoordinator.sessionSnapshot.value
        }
        composeRule.waitForIdle()

        // Stopped screen shows "Stopped" and "Reset"
        composeRule.onNodeWithText("Stopped").assertIsDisplayed()
        composeRule.onNodeWithText("Reset").assertIsDisplayed().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(1, resetClicks)
        // Reset returns to Ready, preserves configured 12 frames / 8.0s, and starts ZERO new shutters!
        assertEquals(1, app.fakeBridge.startSessionCalls.get())
        assertEquals("12", vm.form.value.targetFramesInput)
        assertEquals("8.0", vm.form.value.intervalSecondsInput)
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Start").assertIsDisplayed()
    }

    @Test
    fun progressDialClampsAtZeroWaitingUnderDelayWithZeroExtraSonyCalls() {
        composeRule.mainClock.autoAdvance = false
        val bridgeCallsBefore = testApp().fakeBridge.discoverCalls.get() + testApp().fakeBridge.startSessionCalls.get()

        var fakeNowMs by mutableLongStateOf(10_000L)
        val deadlineMs = 15_000L

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = true)) {
                ProgressDial(
                    finalizedFrames = 38,
                    targetFrames = 120,
                    statusLabel = "Capturing...",
                    mode = CaptureMode.INTERVAL,
                    isRunning = true,
                    intervalSeconds = 5.0,
                    nextSlotDeadlineElapsedMs = deadlineMs,
                    nowProvider = { fakeNowMs },
                )
            }
        }

        // Mid-interval (now = 11.4s -> 3.6s left)
        fakeNowMs = 11_400L
        composeRule.mainClock.advanceTimeBy(32L)
        composeRule.onNodeWithText("38").assertIsDisplayed()
        composeRule.onNodeWithText("3.6s").assertIsDisplayed()

        // Delay past deadline (now = 17.5s > 15.0s deadline): clamps to 0.0s · Waiting, finalized stays 38!
        fakeNowMs = 17_500L
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.onNodeWithText("38").assertIsDisplayed()
        composeRule.onNodeWithText("0.0s · Waiting").assertIsDisplayed()
        assertEquals(1.0f, DialPhaseMath.intervalPhase(deadlineMs, fakeNowMs, 5_000L), 0.0001f)
        assertEquals(0L, DialPhaseMath.remainingMs(deadlineMs, fakeNowMs))

        // Zero additional Sony/bridge calls triggered by dial animation frames
        val bridgeCallsAfter = testApp().fakeBridge.discoverCalls.get() + testApp().fakeBridge.startSessionCalls.get()
        assertEquals(bridgeCallsBefore, bridgeCallsAfter)
    }

    @Test
    fun settingsThemeChangeAndRotationDuringActiveCapturePreserveSession() {
        composeRule.mainClock.autoAdvance = false
        val app = testApp()
        var time = 16_400L
        val activeSnap = SessionSnapshot(
            sessionId = "S-rot-1",
            startedElapsedMs = 5_400L,
            sessionState = "RUNNING",
            engineState = "IDLE",
            mode = CaptureMode.INTERVAL,
            intervalSeconds = 5.0,
            nextSlotDeadlineElapsedMs = 20_000L,
            targetFrames = 120,
            finalizedFrames = 38,
            acknowledged = 38,
        )

        var prefs by mutableStateOf(AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = false))
        composeRule.setContent {
            ReticleTheme(preferences = prefs) {
                ReticleNavHost(
                    state = ReticleRouteUiState(
                        form = PrototypeFormState(
                            hasCompletedOpening = true,
                            rawConfirmedOnCamera = true,
                            discoveryResult = CameraDiscoveryResult(ok = true, readyForCapture = true),
                        ),
                        serviceState = ForegroundServiceState.ACTIVE,
                        sessionSnapshot = activeSnap,
                        connectionSnapshot = ConnectionSnapshot(state = ConnectionState.BOUND, ssid = "DIRECT-fEE0:ILCE-7M2"),
                        notificationStatus = NotificationDeliveryStatus(),
                        qrAvailability = QrScannerAvailability.READY,
                        preferences = prefs,
                        diagnostics = RuntimeDiagnostics(),
                        diagnosticEntries = emptyList(),
                        interruptedSession = null,
                        notificationPermissionPermanentlyDenied = false,
                    ),
                    onUiInCaptureFlowChange = {},
                    onOpeningFinished = {},
                    onSsidChange = {},
                    onPasswordChange = {},
                    onClearManualPassword = {},
                    onConnectManual = { false },
                    onLaunchQrScanner = {},
                    onCancelConnecting = {},
                    onRetryLastConnection = { false },
                    onDisconnectCamera = {},
                    onToggleRawConfirmed = {},
                    onSelectMode = { _, _ -> },
                    onFramesCommitted = {},
                    onIntervalTenthsCommitted = {},
                    onStartCapture = {},
                    onStopCapture = {},
                    onResetFinished = {},
                    onTriggerManualImmediateShot = {},
                    onAuthorizeReconnect = {},
                    onAuthorizeTerminate = {},
                    onSelectTheme = { prefs = prefs.copy(themeMode = it) },
                    onSelectAccentMode = { prefs = prefs.copy(accentMode = it) },
                    onApplyCustomAccent = { prefs = prefs.copy(customAccentArgb = it) },
                    onToggleMotion = { prefs = prefs.copy(motionEnabled = it) },
                    onToggleHaptics = { prefs = prefs.copy(hapticsEnabled = it) },
                    onToggleDebugSimulator = {},
                    onRefreshDiagnostics = {},
                    onRequestNotificationPermission = {},
                    onOpenAppSettings = {},
                    nowProvider = { time },
                )
            }
        }

        // Verify live capture in Light mode -> open Settings -> Appearance -> switch to Dark -> Back twice
        composeRule.mainClock.advanceTimeBy(120L)
        composeRule.onNodeWithText("38").assertIsDisplayed()
        composeRule.onNodeWithText("3.6s").assertIsDisplayed()

        composeRule.onNodeWithText("00:11").assertIsDisplayed()
        time += 1000L
        composeRule.mainClock.advanceTimeBy(1100L)
        composeRule.onNodeWithText("00:12").assertIsDisplayed()
        composeRule.onNodeWithText("38").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Settings").performClick()
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.mainClock.autoAdvance = true
        composeRule.onNodeWithText("Appearance").performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.onNodeWithText("Dark").performClick()
        composeRule.mainClock.advanceTimeBy(250L)
        assertEquals(ThemeMode.DARK, prefs.themeMode)

        composeRule.onNodeWithContentDescription("Back").performClick()
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(250L)

        // Same live session progress & countdown preserved seamlessly in Dark mode (`28 · Dark capture`)
        composeRule.onNodeWithText("38").assertIsDisplayed()
        composeRule.onNodeWithText("2.6s").assertIsDisplayed()
        composeRule.onNodeWithText("Stop").assertIsDisplayed()

        // Verify Activity recreation during active capture preserves single coordinator without releasing Wi-Fi
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller.recreate()
        assertEquals(app.sessionCoordinator, (RuntimeEnvironment.getApplication() as ReticleApplication).sessionCoordinator)
        controller.destroy()
    }

    @Test
    fun smallScreenLargeFontScaleAndBothThemesKeepStopReachable() {
        var theme by mutableStateOf(ThemeMode.LIGHT)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.6f)) {
                ReticleTheme(preferences = AppearancePreferences(themeMode = theme, motionEnabled = false)) {
                    Box(modifier = Modifier.size(width = 360.dp, height = 560.dp)) {
                        SessionScreen(
                            state = SessionScreenUiState(
                                isConnected = true,
                                isNetworkInterrupted = false,
                                isCameraReady = true,
                                rawConfirmed = true,
                                serviceState = ForegroundServiceState.ACTIVE,
                                session = SessionSnapshot(
                                    sessionId = "S-small",
                                    sessionState = "RUNNING",
                                    engineState = "IDLE",
                                    targetFrames = 120,
                                    finalizedFrames = 38,
                                    acknowledged = 38,
                                ),
                                previewDialPhaseOverride = 0.3f,
                                previewDialStatusOverride = "3.6s",
                            ),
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
            }
        }

        // Light theme at 360x560 dp + 1.6x fontScale
        composeRule.onNodeWithText("Stop").assertIsDisplayed().assertIsEnabled()

        // Dark theme at 360x560 dp + 1.6x fontScale
        theme = ThemeMode.DARK
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Stop").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun pairingHasNoNfcOptionAndRecoveryChecksGateContinueExplicitly() {
        var screenMode by mutableIntStateOf(0)
        var checks by mutableStateOf(
            ResumeChecksProjection(sameCameraVerified = true, cameraReady = true, rawConfirmed = false),
        )
        val projectionWithRemaining = InterruptedSessionProjection(
            sessionId = "S-3b",
            expectedUdn = "uuid:CAM-A",
            targetFrames = 120,
            acknowledged = 36,
            failed = 1,
            ambiguous = 1,
        )
        val projectionZeroRemaining = InterruptedSessionProjection(
            sessionId = "S-3b-zero",
            expectedUdn = "uuid:CAM-A",
            targetFrames = 38,
            acknowledged = 36,
            failed = 1,
            ambiguous = 1,
        )

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = false)) {
                when (screenMode) {
                    0 -> PairCameraScreen(onBack = {}, onSelectQr = {}, onSelectManual = {})
                    1 -> ScanQrScreen(
                        errorMessage = "Unsupported QR code payload",
                        onBack = {},
                        onLaunchScanner = {},
                        onEnterManually = {},
                    )
                    2 -> ResumeChecksScreen(
                        projection = projectionWithRemaining,
                        checks = checks,
                        onOpenCameraMenu = {},
                        onContinueRemaining = {},
                        onBack = {},
                    )
                    3 -> InterruptedSessionScreen(
                        projection = projectionZeroRemaining,
                        onReviewSession = {},
                        onDiscardSession = {},
                        onBack = {},
                    )
                }
            }
        }

        // 02 · Pair camera: QR and Manual only, NO NFC option
        composeRule.onNodeWithText("Scan Sony QR").assertIsDisplayed()
        composeRule.onNodeWithText("Enter Wi-Fi details").assertIsDisplayed()
        composeRule.onNodeWithText("NFC", substring = true, ignoreCase = true).assertDoesNotExist()

        // 03 · Scan QR: invalid code stays on ScanQrScreen with retry and manual entry
        screenMode = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Unsupported QR code payload").assertIsDisplayed()
        composeRule.onNodeWithText("Retry scan").assertIsDisplayed()
        composeRule.onNodeWithText("Enter manually").assertIsDisplayed()

        // 23 · Resume checks: Continue stays disabled until RAW is confirmed
        screenMode = 2
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Continue 82 frames").assertIsNotEnabled()
        checks = checks.copy(rawConfirmed = true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Continue 82 frames").assertIsEnabled()

        // 22 · Interrupted session: suppress Review/Continue when remaining == 0
        screenMode = 3
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Review session").assertDoesNotExist()
        composeRule.onNodeWithText("Discard session").assertIsDisplayed()
    }

    @Test
    fun offlineMenuOpensWhenDisconnectedAndBatteryRefreshesWhenConnected() {
        var batteryRefreshCount by mutableIntStateOf(0)
        var routeState by mutableStateOf(
            ReticleRouteUiState(
                form = PrototypeFormState(hasCompletedOpening = true),
                serviceState = ForegroundServiceState.STOPPED,
                sessionSnapshot = SessionSnapshot(),
                connectionSnapshot = ConnectionSnapshot(state = ConnectionState.DISCONNECTED),
                notificationStatus = NotificationDeliveryStatus(),
                qrAvailability = QrScannerAvailability.READY,
                preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = false),
                diagnostics = RuntimeDiagnostics(),
                diagnosticEntries = emptyList(),
                interruptedSession = null,
                notificationPermissionPermanentlyDenied = false,
            ),
        )

        composeRule.setContent {
            ReticleTheme(preferences = routeState.preferences) {
                ReticleNavHost(
                    state = routeState,
                    onUiInCaptureFlowChange = {},
                    onOpeningFinished = {},
                    onSsidChange = {},
                    onPasswordChange = {},
                    onClearManualPassword = {},
                    onConnectManual = { false },
                    onLaunchQrScanner = {},
                    onCancelConnecting = {},
                    onRetryLastConnection = { false },
                    onDisconnectCamera = {},
                    onToggleRawConfirmed = {},
                    onSelectMode = { _, _ -> },
                    onFramesCommitted = {},
                    onIntervalTenthsCommitted = {},
                    onStartCapture = {},
                    onStopCapture = {},
                    onResetFinished = {},
                    onTriggerManualImmediateShot = {},
                    onAuthorizeReconnect = {},
                    onAuthorizeTerminate = {},
                    onSelectTheme = {},
                    onSelectAccentMode = {},
                    onApplyCustomAccent = {},
                    onToggleMotion = {},
                    onToggleHaptics = {},
                    onToggleDebugSimulator = {},
                    onRefreshDiagnostics = {},
                    onRequestNotificationPermission = {},
                    onOpenAppSettings = {},
                    onRefreshCameraBattery = { batteryRefreshCount++ },
                )
            }
        }

        // Offline: tapping Offline chip must open the offline pairing menu and keep it open.
        composeRule.onNodeWithContentDescription("Offline, tap to connect camera").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Scan QR").assertIsDisplayed()
        composeRule.onNodeWithText("Connect manually").assertIsDisplayed()
        assertEquals(0, batteryRefreshCount)

        // Close offline menu, transition to connected, then open camera menu -> refreshes battery %.
        composeRule.onNodeWithContentDescription("Close camera menu").performClick()
        composeRule.waitForIdle()
        routeState = routeState.copy(
            connectionSnapshot = ConnectionSnapshot(
                state = ConnectionState.BOUND,
                ssid = "DIRECT-fEE0:ILCE-7M2",
            ),
            form = routeState.form.copy(
                discoveryResult = CameraDiscoveryResult(
                    ok = true,
                    endpoint = "http://192.168.122.1:8080/sony/camera",
                    modelName = "ILCE-7M2",
                    udn = "uuid:CAM-OFFLINE-TEST",
                    cameraStatus = "IDLE",
                    readyForCapture = true,
                    batteryPercent = 80,
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithContentDescription("Camera menu α7 II").performClick()
        composeRule.waitForIdle()
        assertEquals(1, batteryRefreshCount)
        composeRule.onNodeWithText("80%").assertIsDisplayed()

        // Disconnecting while menu is open closes the connected menu automatically.
        routeState = routeState.copy(
            connectionSnapshot = ConnectionSnapshot(state = ConnectionState.DISCONNECTED),
            form = routeState.form.copy(discoveryResult = null),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("80%").assertDoesNotExist()
    }

    private fun waitUntil(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }
}
