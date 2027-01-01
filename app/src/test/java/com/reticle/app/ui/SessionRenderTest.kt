package com.reticle.app.ui

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.reticle.app.ui.screens.SessionScreenUiState
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.reticle.app.model.ThemeMode
import com.reticle.app.ui.theme.ReticleTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Native Skia review renders. Inspect against preview.html before accepting visual changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h742dp-mdpi", application = ControllableTestApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionRenderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    @Config(qualifiers = "w384dp-h832dp-600dpi")
    fun renderTallDisplay() {
        compose.setContent {
            Box(Modifier.background(Color.White).padding(top = 32.dp)) {
                Preview08Disconnected()
            }
        }
        capture("tall")
    }

    @Test
    @Config(qualifiers = "w384dp-h832dp-night-mdpi")
    fun darkOpeningAndNavigationKeepAnOpaqueBackdrop() {
        val vm = MainViewModel(compose.activity.application)
        vm.setThemeMode(ThemeMode.DARK)
        val darkPrefs = vm.preferences.value
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ReticleTheme(darkPrefs) {
                ReticleRoute(vm, false, {}, {})
            }
        }
        compose.mainClock.advanceTimeBy(32)
        capture("dark-start")
        compose.mainClock.advanceTimeBy(800)
        capture("dark-opening")
        compose.mainClock.advanceTimeBy(2400)
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.mainClock.advanceTimeBy(112)
        capture("dark-transition")
        compose.mainClock.advanceTimeBy(320)
        capture("dark-settings")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.findViewById<android.view.View>(android.R.id.content)
            val image = Bitmap.createBitmap(
                if (name == "99") 320 else view.width,
                if (name == "99") 560 else view.height,
                Bitmap.Config.ARGB_8888,
            )
            view.draw(Canvas(image))
            if (name.startsWith("dark-")) {
                val pixel = image.getPixel(2, 2)
                check(android.graphics.Color.alpha(pixel) == 255 && android.graphics.Color.red(pixel) < 24) {
                    "$name leaked the window background: ${pixel.toUInt().toString(16)}"
                }
            }
            val directory = File("build/reports/session").apply { mkdirs() }
            File(directory, "$name.png").outputStream().use {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test fun renderSessionStates() {
        val page = mutableIntStateOf(11)
        compose.setContent {
            when (page.intValue) {
                // Match the prototype fixture, including its reserved Android status bar.
                11 -> Box(Modifier.background(Color.White).padding(top = 36.dp)) {
                    PreviewSessionHost(SessionScreenUiState(isConnected = true, isNetworkInterrupted = false,
                        isCameraReady = true, configuredFrames = 60, rawConfirmed = true))
                }
                8 -> Preview08Disconnected()
                13 -> Preview13IntervalWheel()
                99 -> CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                    Box(Modifier.size(320.dp, 560.dp)) { Preview16Capturing() }
                }
                12 -> Preview12FramesWheel()
                10 -> Preview10RawConfirmed()
                14 -> Preview14ImmediateMode()
                15 -> Preview15SessionDetails()
                16 -> Preview16Capturing()
                19 -> Preview19Stopped()
                20 -> Preview20Complete()
                28 -> Preview28DarkCapture()
            }
        }
        for (id in listOf(11, 8, 12, 13, 10, 14, 15, 16, 19, 20, 28, 99)) {
            compose.runOnIdle { page.intValue = id }
            capture(id.toString())
        }
    }
}
