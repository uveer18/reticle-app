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
        val directory = File("build/reports/session").apply { mkdirs() }
        for (id in listOf(11, 8, 12, 13, 10, 14, 15, 16, 19, 20, 28, 99)) {
            compose.runOnIdle { page.intValue = id }
            compose.waitForIdle()
            compose.runOnIdle {
                val view = compose.activity.findViewById<android.view.View>(android.R.id.content)
                val image = Bitmap.createBitmap(if (id == 99) 320 else view.width,
                    if (id == 99) 560 else view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                File(directory, "$id.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
    }
}
