package com.reticle.app.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.BuildConfig
import com.reticle.app.diagnostics.DiagnosticEntry
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.NotificationDeliveryStatus
import com.reticle.app.model.RuntimeDiagnostics
import com.reticle.app.model.ThemeMode
import com.reticle.app.ui.components.ReticleAnimatedCheck
import com.reticle.app.ui.components.ReticleBackHeader
import com.reticle.app.ui.components.ReticleHorizontalSlider
import com.reticle.app.ui.components.ReticlePillRow
import com.reticle.app.ui.components.ReticlePrimaryPillButton
import com.reticle.app.ui.components.ReticleSwitch
import com.reticle.app.ui.components.ReticleTextAction
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import com.reticle.app.ui.theme.ReticleRed

/**
 * `25 · Settings`:
 * Shows Appearance, Motion, and Haptics. Keeps diagnostic/simulator access out
 * of the primary interface (exposed only as a secondary debug sheet in debug builds).
 */
@Composable
fun SettingsScreen(
    preferences: AppearancePreferences,
    onOpenAppearance: () -> Unit,
    onToggleMotion: (Boolean) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    // Secondary debug-only diagnostics hooks (never rendered in release builds or primary capture UI)
    diagnostics: RuntimeDiagnostics? = null,
    notificationStatus: NotificationDeliveryStatus? = null,
    diagnosticEntries: List<DiagnosticEntry> = emptyList(),
    debugSimulatorEnabled: Boolean = false,
    sessionActive: Boolean = false,
    onToggleDebugSimulator: ((Boolean) -> Unit)? = null,
    onRefreshDiagnostics: (() -> Unit)? = null,
    onRequestNotificationPermission: (() -> Unit)? = null,
    showDebugFooter: Boolean = BuildConfig.ENABLE_DEBUG_SIMULATOR,
) {
    val colors = LocalReticleColors.current
    var showDebugDialog by remember { mutableStateOf(false) }

    val accentSummary = when (preferences.accentMode) {
        AccentMode.DEFAULT -> "Default"
        AccentMode.MATERIAL_YOU -> "Material You"
        AccentMode.CUSTOM -> formatHexRgb(preferences.customAccentArgb)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        ReticleBackHeader(
            title = "Settings",
            onBack = onBack,
        )

        Spacer(modifier = Modifier.height(28.dp))

        ReticlePillRow(onClick = onOpenAppearance) {
            Text(
                text = "Appearance",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            Text(
                text = "$accentSummary ›",
                color = colors.secondaryInk,
                fontFamily = ReticleFontFamily,
                fontSize = 15.sp,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        ReticlePillRow(
            onClick = { onToggleMotion(!preferences.motionEnabled) },
            role = Role.Switch,
        ) {
            Text(
                text = "Motion",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            ReticleSwitch(
                checked = preferences.motionEnabled,
                onCheckedChange = onToggleMotion,
                contentDescriptionText = "Motion",
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        ReticlePillRow(
            onClick = { onToggleHaptics(!preferences.hapticsEnabled) },
            role = Role.Switch,
        ) {
            Text(
                text = "Haptics",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            ReticleSwitch(
                checked = preferences.hapticsEnabled,
                onCheckedChange = onToggleHaptics,
                contentDescriptionText = "Haptics",
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        if (showDebugFooter && diagnostics != null) {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                ReticleTextAction(
                    text = "Debug diagnostics",
                    color = colors.secondaryInk,
                    onClick = {
                        onRefreshDiagnostics?.invoke()
                        showDebugDialog = true
                    },
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (showDebugDialog && diagnostics != null) {
        AlertDialog(
            onDismissRequest = { showDebugDialog = false },
            title = { Text("Debug Diagnostics", fontFamily = ReticleFontFamily) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Python: ${diagnostics.pythonVersion ?: "loading…"} · Reticle: ${diagnostics.engineVersion ?: "-"} · init: ${diagnostics.pythonInitMs ?: "-"} ms",
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "Heap: ${"%.1f".format(diagnostics.javaHeapUsedMb)} MiB · PSS: ${"%.1f".format(diagnostics.nativePssMb)} MiB · Snapshots: ${diagnostics.bridgeSnapshotCount}",
                        fontSize = 13.sp,
                    )
                    notificationStatus?.let { ns ->
                        Text(
                            text = "Notifications: ${if (ns.notificationsPermitted) "Granted" else "Denied"} · Live Updates: ${if (ns.promotedNotificationsPermitted) "Permitted" else "Fallback"}",
                            fontSize = 13.sp,
                        )
                        if (!ns.notificationsPermitted && onRequestNotificationPermission != null) {
                            TextButton(onClick = onRequestNotificationPermission) {
                                Text("Request notification permission")
                            }
                        }
                    }
                    if (onToggleDebugSimulator != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Loopback Sony simulator", fontSize = 14.sp)
                            ReticleSwitch(
                                checked = debugSimulatorEnabled,
                                enabled = !sessionActive,
                                onCheckedChange = onToggleDebugSimulator,
                                contentDescriptionText = "Debug simulator",
                            )
                        }
                    }
                    diagnosticEntries.takeLast(8).forEach { e ->
                        Text("[${e.level}] ${e.tag}: ${e.message}", fontSize = 11.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDebugDialog = false }) { Text("Close") }
            },
        )
    }
}

/**
 * `26 · Appearance`:
 * Choose Theme (`System`, `Light`, `Dark`) and Accent (`Default`, `Material You`, `Custom`)
 * independently.
 */
@Composable
fun AppearanceScreen(
    preferences: AppearancePreferences,
    onSelectTheme: (ThemeMode) -> Unit,
    onSelectAccentMode: (AccentMode) -> Unit,
    onOpenCustomAccent: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        ReticleBackHeader(
            title = "Appearance",
            onBack = onBack,
        )

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = "Theme",
            color = colors.secondaryInk,
            fontFamily = ReticleFontFamily,
            fontSize = 14.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))

        ThemeOptionRow("System", preferences.themeMode == ThemeMode.SYSTEM) {
            onSelectTheme(ThemeMode.SYSTEM)
        }
        Spacer(modifier = Modifier.height(10.dp))
        ThemeOptionRow("Light", preferences.themeMode == ThemeMode.LIGHT) {
            onSelectTheme(ThemeMode.LIGHT)
        }
        Spacer(modifier = Modifier.height(10.dp))
        ThemeOptionRow("Dark", preferences.themeMode == ThemeMode.DARK) {
            onSelectTheme(ThemeMode.DARK)
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Accent",
            color = colors.secondaryInk,
            fontFamily = ReticleFontFamily,
            fontSize = 14.sp,
        )
        Spacer(modifier = Modifier.height(10.dp))

        ThemeOptionRow("Default", preferences.accentMode == AccentMode.DEFAULT) {
            onSelectAccentMode(AccentMode.DEFAULT)
        }
        Spacer(modifier = Modifier.height(10.dp))
        ThemeOptionRow("Material You", preferences.accentMode == AccentMode.MATERIAL_YOU) {
            onSelectAccentMode(AccentMode.MATERIAL_YOU)
        }
        Spacer(modifier = Modifier.height(10.dp))
        ReticlePillRow(onClick = onOpenCustomAccent) {
            Text(
                text = "Custom",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (preferences.accentMode == AccentMode.CUSTOM) {
                    ReticleAnimatedCheck(checked = true, size = 20.dp)
                }
                Text("›", color = colors.secondaryInk, fontSize = 20.sp)
            }
        }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun ThemeOptionRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalReticleColors.current
    ReticlePillRow(onClick = onClick, role = Role.RadioButton) {
        Text(
            text = label,
            color = colors.ink,
            fontFamily = ReticleFontFamily,
            fontSize = 16.sp,
        )
        if (selected) {
            ReticleAnimatedCheck(checked = true)
        }
    }
}

/**
 * `27 · Custom accent`:
 * Previews changes locally across the full HSV hue spectrum (never restricted
 * to shades of red), plus saturation/value refinement and validated `#RRGGBB`
 * hex input. Apply commits once; Back/Cancel discards uncommitted changes.
 */
@Composable
fun CustomAccentScreen(
    initialColorArgb: Int,
    onApply: (Int) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val initialHsv = remember(initialColorArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(initialColorArgb or (0xFF shl 24), it) }
    }

    var hueFraction by remember(initialColorArgb) { mutableFloatStateOf((initialHsv[0] / 360f).coerceIn(0f, 1f)) }
    var satFraction by remember(initialColorArgb) { mutableFloatStateOf(initialHsv[1].coerceIn(0.15f, 1f)) }
    var valFraction by remember(initialColorArgb) { mutableFloatStateOf(initialHsv[2].coerceIn(0.25f, 1f)) }
    var showFineSliders by remember { mutableStateOf(false) }

    val previewArgb = remember(hueFraction, satFraction, valFraction) {
        AndroidColor.HSVToColor(floatArrayOf(hueFraction * 360f, satFraction, valFraction))
    }
    val previewColor = Color(previewArgb)
    var hexDraft by remember(previewArgb) { mutableStateOf(formatHexRgb(previewArgb)) }
    var hexError by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReticleBackHeader(
            title = "Custom accent",
            subtitle = "Choose an accent for Reticle.",
            onBack = onCancel,
        )

        Spacer(modifier = Modifier.weight(0.7f))

        // Large live color preview circle
        Box(
            modifier = Modifier
                .size(132.dp)
                .clip(CircleShape)
                .background(previewColor)
                .clickable(role = Role.Button) { showFineSliders = !showFineSliders }
                .semantics { contentDescription = "Selected accent preview ${formatHexRgb(previewArgb)}" },
        )

        Spacer(modifier = Modifier.height(32.dp))

        // Primary full-spectrum Hue slider (RTL-aware, moves thumb and fill together)
        ReticleHorizontalSlider(
            value = hueFraction,
            onValueChange = { next ->
                hueFraction = next
                hexError = false
            },
            contentDescriptionText = "Accent hue",
            activeColor = previewColor,
            thumbColor = previewColor,
        )

        if (showFineSliders) {
            Spacer(modifier = Modifier.height(4.dp))
            ReticleHorizontalSlider(
                value = satFraction,
                onValueChange = { next ->
                    satFraction = next.coerceIn(0.05f, 1f)
                    hexError = false
                },
                contentDescriptionText = "Accent saturation",
                activeColor = previewColor,
                thumbColor = previewColor,
            )
            ReticleHorizontalSlider(
                value = valFraction,
                onValueChange = { next ->
                    valFraction = next.coerceIn(0.20f, 1f)
                    hexError = false
                },
                contentDescriptionText = "Accent brightness",
                activeColor = previewColor,
                thumbColor = previewColor,
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Validated editable hex readout (`#ED2024`)
        BasicTextField(
            value = hexDraft,
            onValueChange = { raw ->
                val cleaned = raw.uppercase().take(7)
                hexDraft = cleaned
                val parsed = parseHexRgb(cleaned)
                if (parsed != null) {
                    hexError = false
                    val hsv = FloatArray(3)
                    AndroidColor.colorToHSV(parsed, hsv)
                    hueFraction = (hsv[0] / 360f).coerceIn(0f, 1f)
                    satFraction = hsv[1].coerceIn(0.05f, 1f)
                    valFraction = hsv[2].coerceIn(0.20f, 1f)
                } else {
                    hexError = cleaned.length >= 7
                }
            },
            singleLine = true,
            textStyle = TextStyle(
                color = if (hexError) ReticleRed else colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
                fontFeatureSettings = "tnum",
            ),
            cursorBrush = SolidColor(previewColor),
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .semantics { contentDescription = "Hex color code" },
        )

        Spacer(modifier = Modifier.weight(1f))

        // Apply pill uses the preview color live so the user sees button contrast before committing!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(CircleShape)
                .background(previewColor)
                .clickable(role = Role.Button) { onApply(previewArgb) },
            contentAlignment = Alignment.Center,
        ) {
            val labelColor = if (previewColor.luminanceSafe() > 0.56f) Color(0xFF101010) else Color.White
            Text(
                text = "Apply",
                color = labelColor,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        ReticleTextAction(
            text = "Cancel",
            onClick = onCancel,
        )
        Spacer(modifier = Modifier.height(14.dp))
    }
}

fun formatHexRgb(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

fun parseHexRgb(text: String): Int? {
    val normalized = text.trim().removePrefix("#")
    if (normalized.length != 6) return null
    val rgb = normalized.toIntOrNull(16) ?: return null
    return (0xFF shl 24) or rgb
}

private fun Color.luminanceSafe(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue
