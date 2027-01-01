package com.reticle.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.ThemeMode
import com.reticle.app.ui.screens.*
import com.reticle.app.model.CameraDiscoveryResult
import com.reticle.app.ui.PrototypeFormState
import com.reticle.app.service.HistoryEntry
import com.reticle.app.model.CaptureMode
import com.reticle.app.ui.theme.ReticleTheme
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/** Hardware review of RenderEffect and the editor dialog. No camera or session owner. */
@RunWith(AndroidJUnit4::class)
class SessionGlassTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun cameraSettingsRoundTrip() {
        val bridge = (instrumentation.targetContext.applicationContext as ReticleApplication).pythonBridge
        val endpoint = checkNotNull(bridge.startDebugSimulator())
        try {
            check(endpoint.startsWith("http://127.0.0.1:"))
            val camera = CameraDiscoveryResult(ok = true, endpoint = endpoint, isSimulated = true)
            val controls = bridge.cameraControls(camera, null, "iso", "400") { true }
            check(controls.error == null && controls.rows.single { it.key == "iso" }.value == "400") {
                controls.toString()
            }
        } finally {
            bridge.stopDebugSimulator()
        }
    }

    @Test fun inspectMainScreen() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            val bridge = (instrumentation.targetContext.applicationContext as ReticleApplication).pythonBridge
            val endpoint = checkNotNull(bridge.startDebugSimulator())
            val controls = try {
                bridge.cameraControls(CameraDiscoveryResult(true, endpoint = endpoint, isSimulated = true),
                    null, null, null) { true }
            } finally {
                bridge.stopDebugSimulator()
            }
            check(controls.rows.isNotEmpty())
            var page by mutableStateOf("ready")
            var level by mutableStateOf(0)
            var density = 1f
            var width = 0
            var height = 0
            scenario.onActivity { activity ->
                activity.enableEdgeToEdge()
                density = activity.resources.displayMetrics.density
                val bounds = activity.windowManager.currentWindowMetrics.bounds
                width = bounds.width()
                height = bounds.height()
                activity.setContent {
                    var menu by remember { mutableStateOf(false) }
                    ReticleTheme(AppearancePreferences(themeMode = ThemeMode.LIGHT)) {
                        when (page) {
                            "shooting" -> ShootingScreen(controls, true, { _, _ -> }, { page = "ready" }, "ILCE-7M2")
                            "intro" -> OpeningOverlay({})
                            "settings" -> SettingsScreen(AppearancePreferences(), {}, {}, {}, {},
                                onHistory = { page = "history" })
                            "history" -> HistoryScreen(listOf(
                                HistoryEntry("demo", System.currentTimeMillis(), 127000, CaptureMode.INTERVAL,
                                    5.0, 25, 25, 24, 0, 1, true, true),
                            )) {}
                            else -> SessionScreen(
                                state = SessionScreenUiState(
                                    isConnected = page != "offline", isNetworkInterrupted = false, isCameraReady = page != "offline",
                                    detailsExpanded = level > 0, debugExpanded = level == 2,
                                    cameraMenuOpen = menu || page == "offline", configuredFrames = 60, rawConfirmed = true,
                                    modelName = "ILCE-7M2", cameraReadinessLabel = "Ready",
                                    wifiSsid = "Connected",
                                ),
                                onOpenPairing = {}, onToggleCameraMenu = { menu = !menu },
                                onDismissCameraMenu = { menu = false }, onToggleRawConfirmed = {},
                                onDisconnectCamera = {}, onOpenSettings = {}, onToggleDetails = {}, onDetailLevel = { level = it },
                                onSelectMode = { _, _ -> }, onFramesCommitted = {}, onIntervalTenthsCommitted = {},
                                onStartCapture = { error("Unexpected capture") }, onStopCapture = {},
                                onResetFinished = {}, onTriggerManualImmediateShot = {},
                                onAuthorizeReconnect = {}, onAuthorizeTerminate = {},
                                cameraControls = { SettingLine("Shooting controls", "›", {
                                    menu = false
                                    page = "shooting"
                                }) },
                                offlineMenu = { OfflineMenu(PrototypeFormState(), {}, {}, {}, {}, {}) },
                                debugPanel = {
                                    SectionCaption("Debug")
                                    SettingLine("Engine", "Idle")
                                    SettingLine("Diagnostics", "›", {})
                                },
                            )
                        }
                    }
                }
            }
            for (name in listOf("intro", "settings", "offline", "ready")) {
                scenario.onActivity { page = name }
                capture(name)
                if (name == "settings") {
                    scenario.tap(100 * density, 644 * density)
                    check(page == "history")
                    SystemClock.sleep(400)
                    scenario.tap(110 * density, 220 * density)
                    capture("history")
                }
            }
            scenario.swipeUp(width / 2f, height - 255 * density, 100 * density)
            check(level == 1)
            capture("metrics")
            scenario.swipeUp(width / 2f, height - 407 * density, 100 * density)
            check(level == 2)
            capture("debug")
            scenario.onActivity { level = 0 }
            SystemClock.sleep(450)
            // Touch only the fixture. The header chip travels into the expanded panel.
            scenario.tap(width - 100 * density, 72 * density)
            capture("camera")
            scenario.tap(132 * density, 334 * density)
            check(page == "shooting")
            capture("shooting")
            scenario.tap(82 * density, 414 * density)
            capture("iso")
            scenario.onActivity { page = "ready" }
            SystemClock.sleep(600)
            scenario.tap(width * .16f, height - 100 * density)
            capture("editor")
        }
    }

    private fun ActivityScenario<ComponentActivity>.swipeUp(x: Float, y: Float, distance: Float) {
        checkForeground()
        val down = SystemClock.uptimeMillis()
        for (i in 0..10) {
            val action = when (i) {
                0 -> MotionEvent.ACTION_DOWN
                10 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y - i * distance / 10, 0)
            onActivity { it.dispatchTouchEvent(event) }
            event.recycle()
            SystemClock.sleep(16)
        }
        instrumentation.waitForIdleSync()
    }

    private fun ActivityScenario<ComponentActivity>.tap(x: Float, y: Float) {
        checkForeground()
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            onActivity { it.dispatchTouchEvent(event) }
            event.recycle()
        }
        instrumentation.waitForIdleSync()
    }

    private fun checkForeground() {
        val automation = instrumentation.uiAutomation
        val expected = instrumentation.targetContext.packageName
        repeat(30) {
            if (automation.rootInActiveWindow?.packageName?.toString() == expected) return
            SystemClock.sleep(100)
        }
        error("Reticle did not gain focus (expected $expected, active window available: ${automation.rootInActiveWindow != null})")
    }

    private fun capture(name: String) {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(800)
        checkForeground()
        val automation = instrumentation.uiAutomation
        val bitmap = checkNotNull(automation.takeScreenshot())
        File(instrumentation.targetContext.cacheDir, "reticle-$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        bitmap.recycle()
    }
}
