package com.reticle.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.ThemeMode
import com.reticle.app.bridge.ShootingControl
import com.reticle.app.bridge.ShootingControls
import com.reticle.app.ui.screens.ShootingScreen
import com.reticle.app.ui.components.MechanicalWheel
import com.reticle.app.ui.components.ReticleHorizontalSlider
import com.reticle.app.ui.components.ReticleSwitch
import com.reticle.app.ui.components.WheelPhysics
import com.reticle.app.ui.components.WheelSpecs
import com.reticle.app.ui.screens.CustomAccentScreen
import com.reticle.app.ui.theme.ReticleTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Deterministic unit + Robolectric Compose UI tests covering:
 * - Both MechanicalWheels under a fake clock: direction, fractional accumulation,
 *   strict bounds & no blocked-bound haptics, renewed input at 950 ms, visibility
 *   at 999 ms after settle, gone after 1150 ms, fling interruption, independent
 *   selection, and TalkBack semantics/custom actions.
 * - RTL horizontal sliders, switch endpoints, and full-spectrum CustomAccentScreen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h720dp-xhdpi")
class MechanicalWheelAndControlsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class CountingHaptics : HapticFeedback {
        var ticks = 0
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            ticks += 1
        }
    }

    @Test
    fun cameraWheelUsesLiveCandidatesAndOnlyAppliesExplicitly() {
        val changes = mutableListOf<Pair<String?, String?>>()
        val controls = ShootingControls(listOf(
            ShootingControl("iso", "ISO", "AUTO", listOf("AUTO", "250", "12800")),
            ShootingControl("aperture", "Aperture", "f/4.0", listOf("f/4.0", "f/5.6")),
        ))
        composeRule.setContent {
            ReticleTheme(AppearancePreferences(themeMode = ThemeMode.DARK)) {
                ShootingScreen(controls, true, { key, value -> changes.add(key to value) }, {})
            }
        }
        composeRule.onNodeWithTag("wheel_shoot_iso").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        composeRule.onNodeWithText("12800").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.onNodeWithText("All values").performClick()
        composeRule.onNode(hasText("250") and hasClickAction()).performClick()
        assertEquals(0, changes.size)
        composeRule.onNodeWithText("Apply").performClick()
        assertEquals(listOf("iso" to "250"), changes)
    }

    @Test
    fun exactIntervalEntryUsesSupportedTenthsWithoutRoundingOrClamping() {
        assertEquals(1, WheelSpecs.parseIntervalTenths(".1"))
        assertEquals(51, WheelSpecs.parseIntervalTenths("5,10"))
        assertEquals(36000, WheelSpecs.parseIntervalTenths("3600.0"))
        listOf("", "0", "-1", "NaN", "0.15", "3600.1", "1.2.3").forEach {
            assertEquals(null, WheelSpecs.parseIntervalTenths(it))
        }
    }

    @Test
    fun wheelPhysicsDirectionFractionalAccumulationAndStrictBounds() {
        val frames = WheelPhysics(WheelSpecs.MIN_FRAMES, WheelSpecs.MAX_FRAMES, initialIndex = 120)
        // Fractional drag (< 32 px step) accumulates without prematurely advancing.
        assertFalse(frames.applyDragPx(dyPx = -12f, stepPx = 32f))
        assertEquals(120, frames.selectedIndex)
        assertTrue(frames.applyDragPx(dyPx = -10f, stepPx = 32f)) // total -22 px -> 120.69 rounds to 121
        assertEquals(121, frames.selectedIndex)

        // Downward drag (dy > 0) decreases value.
        assertTrue(frames.applyDragPx(dyPx = 32f, stepPx = 32f))
        assertEquals(120, frames.selectedIndex)

        // Bounds: no wrap and no detent change event at min/max.
        frames.syncToIndex(WheelSpecs.MIN_FRAMES)
        assertFalse(frames.applyDragPx(dyPx = 128f, stepPx = 32f))
        assertEquals(WheelSpecs.MIN_FRAMES, frames.selectedIndex)

        frames.syncToIndex(WheelSpecs.MAX_FRAMES)
        assertFalse(frames.applyDragPx(dyPx = -128f, stepPx = 32f))
        assertEquals(WheelSpecs.MAX_FRAMES, frames.selectedIndex)

        // Interval wheel (tenths of second: 50 == 5.0s)
        val interval = WheelPhysics(WheelSpecs.MIN_INTERVAL_TENTHS, WheelSpecs.MAX_INTERVAL_TENTHS, initialIndex = 50)
        assertTrue(interval.applyDragPx(dyPx = -32f, stepPx = 32f))
        assertEquals(51, interval.selectedIndex)
        assertEquals("5.1s", WheelSpecs.formatIntervalTenths(interval.selectedIndex))
        assertTrue(interval.applyDragPx(dyPx = 64f, stepPx = 32f))
        assertEquals(49, interval.selectedIndex)
        assertEquals("4.9s", WheelSpecs.formatIntervalTenths(interval.selectedIndex))
    }

    @Test
    fun bothWheelsFakeClockTimingRenewal950msVisible999msGoneAfter1150ms() {
        composeRule.mainClock.autoAdvance = false

        var frames by mutableIntStateOf(120)
        var intervalTenths by mutableIntStateOf(50)
        var activeWheel by mutableStateOf<String?>(null)
        var epoch by mutableIntStateOf(0)

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = true)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    MechanicalWheel(
                        wheelId = "frames",
                        label = "Frames",
                        selectedIndex = frames,
                        minIndex = WheelSpecs.MIN_FRAMES,
                        maxIndex = WheelSpecs.MAX_FRAMES,
                        formatValue = WheelSpecs::formatFrames,
                        activeWheelId = activeWheel,
                        previewEpoch = epoch,
                        enabled = true,
                        onActivate = { id -> activeWheel = id; epoch++ },
                        onMovingChange = {},
                        onCommitIndex = { frames = it },
                    )
                    MechanicalWheel(
                        wheelId = "interval",
                        label = "Interval",
                        selectedIndex = intervalTenths,
                        minIndex = WheelSpecs.MIN_INTERVAL_TENTHS,
                        maxIndex = WheelSpecs.MAX_INTERVAL_TENTHS,
                        formatValue = WheelSpecs::formatIntervalTenths,
                        activeWheelId = activeWheel,
                        previewEpoch = epoch,
                        enabled = true,
                        onActivate = { id -> activeWheel = id; epoch++ },
                        onMovingChange = {},
                        onCommitIndex = { intervalTenths = it },
                    )
                }
            }
        }

        // Helper to run the exact fake-clock sequence on either wheel
        fun verifyWheelClock(wheelId: String, expectedPrev: String, expectedNext: String) {
            composeRule.onNodeWithTag("wheel_${wheelId}_prev", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("wheel_${wheelId}_next", useUnmergedTree = true).assertDoesNotExist()

            // Tap to reveal neighbours
            composeRule.onNodeWithTag("wheel_$wheelId").performTouchInput { click() }
            composeRule.mainClock.advanceTimeBy(40L)
            composeRule.onNodeWithTag("wheel_${wheelId}_prev", useUnmergedTree = true).assertTextEquals(expectedPrev)
            composeRule.onNodeWithTag("wheel_${wheelId}_next", useUnmergedTree = true).assertTextEquals(expectedNext)

            // Advance to 950 ms from activation -> still visible, renew input at 950 ms
            composeRule.mainClock.advanceTimeBy(910L)
            composeRule.onNodeWithTag("wheel_${wheelId}_prev", useUnmergedTree = true).assertExists()

            // Renew input at 950 ms -> restarts the 1000 ms hold window
            composeRule.onNodeWithTag("wheel_$wheelId").performTouchInput { click() }
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.onNodeWithTag("wheel_${wheelId}_prev", useUnmergedTree = true).assertExists()
            composeRule.onNodeWithTag("wheel_${wheelId}_next", useUnmergedTree = true).assertExists()

            // Advance to 999 ms after renewed settle -> MUST STILL BE VISIBLE
            composeRule.mainClock.advanceTimeBy(499L)
            composeRule.onNodeWithTag("wheel_${wheelId}_prev", useUnmergedTree = true).assertExists()
            composeRule.onNodeWithTag("wheel_${wheelId}_next", useUnmergedTree = true).assertExists()

            // Advance past 1150 ms total (1000 ms hold + 150 ms fade out + frame settle) -> GONE
            composeRule.mainClock.advanceTimeBy(200L)
            composeRule.onNodeWithTag("wheel_${wheelId}_prev", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("wheel_${wheelId}_next", useUnmergedTree = true).assertDoesNotExist()
        }

        verifyWheelClock(wheelId = "frames", expectedPrev = "119", expectedNext = "121")
        verifyWheelClock(wheelId = "interval", expectedPrev = "4.9s", expectedNext = "5.1s")
    }

    @Test
    fun wheelIndependentSelectionAndBlockedBoundsNoHaptics() {
        composeRule.mainClock.autoAdvance = false

        var frames by mutableIntStateOf(1) // at min bound!
        var intervalTenths by mutableIntStateOf(WheelSpecs.MAX_INTERVAL_TENTHS) // at max bound!
        var activeWheel by mutableStateOf<String?>(null)
        var epoch by mutableIntStateOf(0)
        val haptics = CountingHaptics()

        composeRule.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, hapticsEnabled = true)) {
                    Row(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        MechanicalWheel(
                            wheelId = "frames",
                            label = "Frames",
                            selectedIndex = frames,
                            minIndex = WheelSpecs.MIN_FRAMES,
                            maxIndex = WheelSpecs.MAX_FRAMES,
                            formatValue = WheelSpecs::formatFrames,
                            activeWheelId = activeWheel,
                            previewEpoch = epoch,
                            enabled = true,
                            onActivate = { id -> activeWheel = id; epoch++ },
                            onMovingChange = {},
                            onCommitIndex = { frames = it },
                        )
                        MechanicalWheel(
                            wheelId = "interval",
                            label = "Interval",
                            selectedIndex = intervalTenths,
                            minIndex = WheelSpecs.MIN_INTERVAL_TENTHS,
                            maxIndex = WheelSpecs.MAX_INTERVAL_TENTHS,
                            formatValue = WheelSpecs::formatIntervalTenths,
                            activeWheelId = activeWheel,
                            previewEpoch = epoch,
                            enabled = true,
                            onActivate = { id -> activeWheel = id; epoch++ },
                            onMovingChange = {},
                            onCommitIndex = { intervalTenths = it },
                        )
                    }
                }
            }
        }

        // At min bound (Frames = 1): prev neighbour hidden, downward swipe produces 0 haptic ticks and never wraps.
        composeRule.onNodeWithTag("wheel_frames").performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 140f, durationMillis = 120L)
        }
        composeRule.mainClock.advanceTimeBy(120L)
        assertEquals(1, frames)
        assertEquals(0, haptics.ticks)
        composeRule.onNodeWithTag("wheel_frames_prev", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("wheel_frames_next", useUnmergedTree = true).assertTextEquals("2")

        // Switching to Interval wheel immediately hides Frames wheel's neighbour preview!
        composeRule.onNodeWithTag("wheel_interval").performTouchInput {
            swipeUp(startY = centerY, endY = centerY - 140f, durationMillis = 120L)
        }
        composeRule.mainClock.advanceTimeBy(220L)
        // At max bound (3600.0s): next neighbour hidden, upward swipe emits 0 haptics and never wraps.
        assertEquals(WheelSpecs.MAX_INTERVAL_TENTHS, intervalTenths)
        assertEquals(0, haptics.ticks)
        composeRule.onNodeWithTag("wheel_frames_next", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("wheel_interval_next", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("wheel_interval_prev", useUnmergedTree = true).assertTextEquals("3599.9s")
    }

    @Test
    fun wheelFlingCanBeInterruptedMidCoast() {
        composeRule.mainClock.autoAdvance = false

        var frames by mutableIntStateOf(120)
        var activeWheel by mutableStateOf<String?>(null)
        var epoch by mutableIntStateOf(0)
        var movingState by mutableStateOf(false)

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT, motionEnabled = true)) {
                MechanicalWheel(
                    wheelId = "frames",
                    label = "Frames",
                    selectedIndex = frames,
                    minIndex = WheelSpecs.MIN_FRAMES,
                    maxIndex = WheelSpecs.MAX_FRAMES,
                    formatValue = WheelSpecs::formatFrames,
                    activeWheelId = activeWheel,
                    previewEpoch = epoch,
                    enabled = true,
                    onActivate = { id -> activeWheel = id; epoch++ },
                    onMovingChange = { movingState = it },
                    onCommitIndex = { frames = it },
                )
            }
        }

        // Fast upward fling starts spring coast across multiple steps
        composeRule.onNodeWithTag("wheel_frames").performTouchInput {
            swipeUp(startY = bottom - 10f, endY = top + 10f, durationMillis = 35L)
        }
        // Advance only 32 ms (mid-fling spring)
        composeRule.mainClock.advanceTimeBy(32L)

        // Interrupt mid-fling by tapping wheel
        composeRule.onNodeWithTag("wheel_frames").performTouchInput { click() }
        composeRule.mainClock.advanceTimeBy(16L)
        val interruptedValue = frames
        assertFalse("Moving should stop immediately after fling interruption", movingState)
        assertTrue("Expected frames to advance upward from 120, got $interruptedValue", interruptedValue > 120)

        // Advancing further time must NOT continue coasting!
        composeRule.mainClock.advanceTimeBy(500L)
        assertEquals(interruptedValue, frames)
    }

    @Test
    fun wheelTalkBackSemanticsAndCustomActionsStepReliably() {
        var frames by mutableIntStateOf(120)
        var intervalTenths by mutableIntStateOf(50)
        var activeWheel by mutableStateOf<String?>(null)
        var epoch by mutableIntStateOf(0)

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT)) {
                Row {
                    MechanicalWheel(
                        wheelId = "frames",
                        label = "Frames",
                        selectedIndex = frames,
                        minIndex = WheelSpecs.MIN_FRAMES,
                        maxIndex = WheelSpecs.MAX_FRAMES,
                        formatValue = WheelSpecs::formatFrames,
                        activeWheelId = activeWheel,
                        previewEpoch = epoch,
                        enabled = true,
                        onActivate = { id -> activeWheel = id; epoch++ },
                        onMovingChange = {},
                        onCommitIndex = { frames = it },
                        parseExactInput = { it.toIntOrNull() },
                    )
                    MechanicalWheel(
                        wheelId = "interval",
                        label = "Interval",
                        selectedIndex = intervalTenths,
                        minIndex = WheelSpecs.MIN_INTERVAL_TENTHS,
                        maxIndex = WheelSpecs.MAX_INTERVAL_TENTHS,
                        formatValue = WheelSpecs::formatIntervalTenths,
                        activeWheelId = activeWheel,
                        previewEpoch = epoch,
                        enabled = true,
                        onActivate = { id -> activeWheel = id; epoch++ },
                        onMovingChange = {},
                        onCommitIndex = { intervalTenths = it },
                        parseExactInput = { it.toDoubleOrNull()?.let(WheelSpecs::secondsToTenths) },
                    )
                }
            }
        }

        val framesNode = composeRule.onNodeWithContentDescription("Frames")
        framesNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "120"))
        val framesActions = framesNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue(framesActions.any { it.label == "Increase Frames" })
        assertTrue(framesActions.any { it.label == "Decrease Frames" })
        assertTrue(framesActions.any { it.label == "Enter exact Frames" })

        composeRule.runOnIdle {
            framesActions.first { it.label == "Increase Frames" }.action()
        }
        composeRule.waitForIdle()
        assertEquals(121, frames)

        val intervalNode = composeRule.onNodeWithContentDescription("Interval")
        intervalNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "5.0s"))
        val intervalActions = intervalNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        composeRule.runOnIdle {
            intervalActions.first { it.label == "Decrease Interval" }.action()
        }
        composeRule.waitForIdle()
        assertEquals(49, intervalTenths)

        val editor = framesNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .first { it.label == "Enter exact Frames" }
        composeRule.runOnIdle {
            editor.action()
        }
        val entry = composeRule.onNodeWithContentDescription("Exact Frames")
        entry.performTextReplacement("10000")
        entry.assertTextEquals("10000")
        composeRule.onNodeWithText("Done").assertIsNotEnabled()
        entry.performTextReplacement("9999")
        entry.assertTextEquals("9999")
        composeRule.onNodeWithText("Done").assertIsEnabled().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(9999, frames)
        assertEquals(49, intervalTenths)

        composeRule.onNodeWithTag("wheel_frames").performTouchInput { longClick() }
        entry.performTextReplacement("240")
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithText("Done").assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        composeRule.waitForIdle()
        assertEquals(240, frames)
    }

    @Test
    fun rtlHorizontalSliderMirrorsLogicalValueAndSupportsTalkBackSetProgress() {
        var ltrValue by mutableFloatStateOf(0.5f)
        var rtlValue by mutableFloatStateOf(0.5f)

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT)) {
                Column(modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        ReticleHorizontalSlider(
                            value = ltrValue,
                            onValueChange = { ltrValue = it },
                            contentDescriptionText = "LTR Slider",
                        )
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        ReticleHorizontalSlider(
                            value = rtlValue,
                            onValueChange = { rtlValue = it },
                            contentDescriptionText = "RTL Slider",
                        )
                    }
                }
            }
        }

        // Tap near physical right edge (90% width): LTR -> high (~0.9), RTL -> low (~0.1)
        composeRule.onNodeWithContentDescription("LTR Slider").performTouchInput {
            click(Offset(width * 0.90f, centerY))
        }
        composeRule.onNodeWithContentDescription("RTL Slider").performTouchInput {
            click(Offset(width * 0.90f, centerY))
        }
        composeRule.waitForIdle()
        assertTrue("Expected LTR right-tap > 0.75, got $ltrValue", ltrValue > 0.75f)
        assertTrue("Expected RTL right-tap < 0.25, got $rtlValue", rtlValue < 0.25f)

        // Tap near physical left edge (10% width): RTL -> high (~0.9)
        composeRule.onNodeWithContentDescription("RTL Slider").performTouchInput {
            click(Offset(width * 0.10f, centerY))
        }
        composeRule.waitForIdle()
        assertTrue("Expected RTL left-tap > 0.75, got $rtlValue", rtlValue > 0.75f)

        // TalkBack setProgress action
        composeRule.onNodeWithContentDescription("RTL Slider").performSemanticsAction(SemanticsActions.SetProgress) {
            it(0.65f)
        }
        composeRule.waitForIdle()
        assertEquals(0.65f, rtlValue, 0.01f)
        composeRule.onNodeWithContentDescription("RTL Slider")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "65%"))
    }

    @Test
    fun reticleSwitchTogglesEndpointsWithSwitchSemantics() {
        var checked by mutableStateOf(false)
        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT)) {
                ReticleSwitch(
                    checked = checked,
                    onCheckedChange = { checked = it },
                    contentDescriptionText = "Motion",
                )
            }
        }

        val node = composeRule.onNodeWithContentDescription("Motion")
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Off"))

        node.performClick()
        composeRule.waitForIdle()
        assertTrue(checked)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "On"))

        node.performClick()
        composeRule.waitForIdle()
        assertFalse(checked)
        node.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
    }

    @Test
    fun customAccentAcceptsNonRedColorsCancelDiscardsApplyCommitsOnce() {
        val applied = mutableListOf<Int>()
        var cancelled = 0

        composeRule.setContent {
            ReticleTheme(preferences = AppearancePreferences(themeMode = ThemeMode.LIGHT)) {
                CustomAccentScreen(
                    initialColorArgb = AppearancePreferences.DEFAULT_ACCENT_ARGB,
                    onApply = { applied.add(it) },
                    onCancel = { cancelled++ },
                )
            }
        }

        // Enter a non-red blue color (#2563EB)
        val hexField = composeRule.onNodeWithContentDescription("Hex color code")
        hexField.performTextClearance()
        hexField.performTextInput("#2563EB")
        composeRule.waitForIdle()

        // Cancel discards without committing
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(1, cancelled)
        assertTrue("Cancel must not commit custom accent", applied.isEmpty())

        // Apply commits exact non-red ARGB once
        composeRule.onNodeWithText("Apply").performClick()
        composeRule.waitForIdle()
        assertEquals(1, applied.size)
        assertEquals(0xFF2563EB.toInt(), applied.single())
    }
}
