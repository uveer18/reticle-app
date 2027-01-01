package com.reticle.app.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import com.reticle.app.ui.theme.LocalHapticsEnabled

/**
 * Maximum-strength tactile feedback helper using Android 13+ [VibratorManager]
 * hardware primitives / full-amplitude [VibrationEffect] while preserving Compose's
 * [LocalHapticFeedback] hook for deterministic unit tests and honoring [LocalHapticsEnabled].
 */
@Stable
class ReticleHaptics(
    private val enabled: Boolean,
    private val composeHaptic: HapticFeedback,
    private val view: View?,
    private val vibrator: Vibrator?,
) {
    private val touchAttributes: VibrationAttributes? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
            }.getOrNull()
        } else {
            null
        }

    /** Crisp max-strength mechanical tick for every dial/wheel detent and slider notch. */
    fun detent() {
        if (!enabled) return
        composeHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        vibrateHardware(
            primitives = intArrayOf(VibrationEffect.Composition.PRIMITIVE_CLICK),
            delaysMs = intArrayOf(0),
            scales = floatArrayOf(1.0f),
            fallbackDurationMs = 18L,
            fallbackViewFlag = HapticFeedbackConstants.CLOCK_TICK,
        )
    }

    /** Strong tactile click for standard buttons, navigation arrows, tabs, and rows. */
    fun button() {
        if (!enabled) return
        composeHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        vibrateHardware(
            primitives = intArrayOf(VibrationEffect.Composition.PRIMITIVE_CLICK),
            delaysMs = intArrayOf(0),
            scales = floatArrayOf(1.0f),
            fallbackDurationMs = 24L,
            fallbackViewFlag = HapticFeedbackConstants.KEYBOARD_TAP,
        )
    }

    /** Heavy shutter-button style double impulse for primary actions (Start/Stop/Connect/Reset/Apply). */
    fun primaryAction() {
        if (!enabled) return
        composeHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
        vibrateHardware(
            primitives = intArrayOf(
                VibrationEffect.Composition.PRIMITIVE_THUD,
                VibrationEffect.Composition.PRIMITIVE_CLICK,
            ),
            delaysMs = intArrayOf(0, 12),
            scales = floatArrayOf(1.0f, 1.0f),
            fallbackDurationMs = 34L,
            fallbackViewFlag = HapticFeedbackConstants.CONFIRM,
        )
    }

    /** Distinct max-strength toggle impulse for switches, checkboxes, and theme selections. */
    fun toggle(checked: Boolean) {
        if (!enabled) return
        composeHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (checked) {
            vibrateHardware(
                primitives = intArrayOf(
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                ),
                delaysMs = intArrayOf(0, 14),
                scales = floatArrayOf(1.0f, 1.0f),
                fallbackDurationMs = 26L,
                fallbackViewFlag = HapticFeedbackConstants.TOGGLE_ON,
            )
        } else {
            vibrateHardware(
                primitives = intArrayOf(VibrationEffect.Composition.PRIMITIVE_CLICK),
                delaysMs = intArrayOf(0),
                scales = floatArrayOf(0.95f),
                fallbackDurationMs = 22L,
                fallbackViewFlag = HapticFeedbackConstants.TOGGLE_OFF,
            )
        }
    }

    private fun vibrateHardware(
        primitives: IntArray,
        delaysMs: IntArray,
        scales: FloatArray,
        fallbackDurationMs: Long,
        fallbackViewFlag: Int,
    ) {
        val vib = vibrator
        if (vib != null && runCatching { vib.hasVibrator() }.getOrDefault(false)) {
            val dispatched = runCatching {
                val effect = buildEffect(vib, primitives, delaysMs, scales, fallbackDurationMs)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && touchAttributes != null) {
                    vib.vibrate(effect, touchAttributes)
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(effect)
                }
                true
            }.getOrDefault(false)
            if (dispatched) return
        }
        runCatching {
            @Suppress("DEPRECATION")
            view?.performHapticFeedback(
                fallbackViewFlag,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING,
            )
        }
    }

    private fun buildEffect(
        vib: Vibrator,
        primitives: IntArray,
        delaysMs: IntArray,
        scales: FloatArray,
        fallbackDurationMs: Long,
    ): VibrationEffect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val supported = runCatching { vib.areAllPrimitivesSupported(*primitives) }.getOrDefault(false)
            if (supported) {
                val comp = VibrationEffect.startComposition()
                for (i in primitives.indices) {
                    comp.addPrimitive(primitives[i], scales[i], delaysMs[i])
                }
                return comp.compose()
            }
        }
        if (runCatching { vib.hasAmplitudeControl() }.getOrDefault(false)) {
            return VibrationEffect.createOneShot(fallbackDurationMs, 255)
        }
        return VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
    }
}

@Composable
fun rememberReticleHaptics(): ReticleHaptics {
    val enabled = LocalHapticsEnabled.current
    val composeHaptic = LocalHapticFeedback.current
    val view = LocalView.current
    val context = LocalContext.current
    val vibrator = remember(context) { resolveDeviceVibrator(context) }
    return remember(enabled, composeHaptic, view, vibrator) {
        ReticleHaptics(
            enabled = enabled,
            composeHaptic = composeHaptic,
            view = view,
            vibrator = vibrator,
        )
    }
}

private fun resolveDeviceVibrator(context: Context): Vibrator? = runCatching {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
}.getOrNull()
