package com.reticle.app.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.defaultMinSize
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
import com.reticle.app.service.HistoryEntry
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import java.text.DateFormat
import java.util.Date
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

@Composable
fun SettingsScreen(
    preferences: AppearancePreferences,
    onOpenAppearance: () -> Unit,
    onToggleMotion: (Boolean) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sessionActive: Boolean = false,
    autoQueue: Boolean = preferences.autoQueue,
    onQueue: (Boolean) -> Unit = {},
    onKeep: (Boolean) -> Unit = {},
    onAccent: (AccentMode) -> Unit = {},
    onCustom: () -> Unit = {},
    onReplay: () -> Unit = {},
    onDiagnostics: () -> Unit = {},
    onHistory: () -> Unit = {},
) {
    val colors = LocalReticleColors.current
    Column(modifier.fillMaxSize().background(colors.background).statusBarsPadding()
        .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp)) {
        SettingsHeading("Settings", onBack)
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clickable(onClick = onOpenAppearance).padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("Appearance", Modifier.weight(1f), fontSize = 11.sp, color = colors.secondaryInk,
                letterSpacing = 1.1.sp, fontWeight = FontWeight.Medium)
            Text("›", color = colors.secondaryInk, fontSize = 21.sp)
        }
        val material = if (colors.isDark) androidx.compose.material3.dynamicDarkColorScheme(
            androidx.compose.ui.platform.LocalContext.current) else androidx.compose.material3.dynamicLightColorScheme(
            androidx.compose.ui.platform.LocalContext.current)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Triple(AccentMode.DEFAULT, "Default", ReticleRed),
                Triple(AccentMode.MATERIAL_YOU, "Material You", material.primary),
                Triple(AccentMode.CUSTOM, "Custom", Color(preferences.customAccentArgb))).forEach { (id, name, color) ->
                val selected = preferences.accentMode == id
                Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable {
                    if (id == AccentMode.CUSTOM) onCustom() else onAccent(id)
                }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(48.dp).then(if (selected) Modifier.border(1.5.dp, colors.ink, CircleShape)
                        else Modifier), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(38.dp).background(color, CircleShape))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(name, color = if (selected) colors.ink else colors.secondaryInk,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, fontSize = 12.sp)
                }
            }
        }
        if (preferences.accentMode == AccentMode.CUSTOM) SettingLine("Accent color", formatHexRgb(preferences.customAccentArgb), onCustom)
        PreferenceToggle("Reduce motion", !preferences.motionEnabled) { onToggleMotion(!it) }
        PreferenceToggle("Haptics", preferences.hapticsEnabled, change = onToggleHaptics)
        SettingLine("Replay introduction", "›", onReplay, !sessionActive)
        SectionCaption("Capture")
        PreferenceToggle("Auto-queue immediate shots", autoQueue, !sessionActive, onQueue)
        PreferenceToggle("Keep details expanded", preferences.keepDetailsExpanded, change = onKeep)
        SettingLine("History", "›", onHistory)
        SectionCaption("About")
        SettingLine("Diagnostics", "›", onDiagnostics)
        Column(Modifier.padding(horizontal = 9.dp, vertical = 18.dp)) {
            Text("Reticle", fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = (-1).sp, color = colors.ink)
            Text("A wireless intervalometer for Sony cameras. Set a shooting interval, adjust camera settings and review each sequence from your phone.",
                Modifier.padding(vertical = 10.dp), fontSize = 14.sp, lineHeight = 21.sp, color = colors.secondaryInk)
            Text("Created by Udayveer", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = colors.ink)
            Text("Version ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 5.dp),
                fontSize = 12.sp, color = colors.secondaryInk)
        }
    }
}

@Composable
internal fun SettingsHeading(title: String, back: () -> Unit) {
    val colors = LocalReticleColors.current
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 22.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).clickable(onClick = back).semantics { contentDescription = "Back" },
            contentAlignment = Alignment.Center) {
            Text("‹", fontSize = 32.sp, color = colors.ink)
        }
        Text(title, Modifier.padding(start = 9.dp), fontSize = 27.sp, fontWeight = FontWeight(550),
            color = colors.ink, letterSpacing = (-1.3).sp)
    }
}

@Composable
internal fun SectionCaption(title: String) {
    Text(title.uppercase(), Modifier.padding(start = 9.dp, top = 19.dp, bottom = 8.dp),
        color = LocalReticleColors.current.secondaryInk, fontSize = 11.sp, letterSpacing = 1.1.sp)
}

@Composable
internal fun SettingLine(title: String, value: String, action: (() -> Unit)? = null, enabled: Boolean = true) {
    val colors = LocalReticleColors.current
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
        .then(if (action != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = action) else Modifier)
        .padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = if (enabled) colors.ink else colors.secondaryInk, fontSize = 15.sp)
        Text(value, color = colors.secondaryInk, fontSize = if (value == "›") 22.sp else 13.sp)
    }
}

@Composable
private fun PreferenceToggle(title: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit) {
    val colors = LocalReticleColors.current
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
        .clickable(enabled = enabled) { change(!checked) }.padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = if (enabled) colors.ink else colors.secondaryInk, fontSize = 15.sp)
        ReticleSwitch(checked, change, title, enabled = enabled)
    }
}

@Composable
internal fun DiagnosticsScreen(
    state: com.reticle.app.ui.ReticleRouteUiState,
    readiness: String,
    back: () -> Unit,
    refresh: () -> Unit,
    toggleSimulator: (Boolean) -> Unit,
    requestPermission: () -> Unit,
) {
    val colors = LocalReticleColors.current
    val runtime = state.diagnostics
    val notifications = state.notificationStatus
    val camera = state.form.discoveryResult
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()
        .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp)) {
        SettingsHeading("Diagnostics", back)
        SectionCaption("Runtime")
        SettingLine("Python", runtime.pythonVersion ?: "Loading")
        SettingLine("Bridge", "Chaquopy")
        SettingLine("Engine", runtime.engineVersion ?: "—")
        SettingLine("Foreground service", state.serviceState.name.lowercase().replaceFirstChar { it.uppercase() })
        SectionCaption("Connection")
        SettingLine("Camera", camera?.modelName ?: "—")
        SettingLine("Wi-Fi", if (camera?.isSimulated == true) "Simulator" else state.connectionSnapshot.state.name)
        SettingLine("Readiness", readiness)
        SectionCaption("Notifications")
        SettingLine("Permission", if (notifications.notificationsPermitted) "Granted" else "Request ›",
            if (notifications.notificationsPermitted) null else requestPermission)
        SettingLine("Live Updates", if (notifications.promotedNotificationsPermitted) "Permitted" else "Fallback")
        SectionCaption("Debug")
        SettingLine("Heap / PSS", "%.1f / %.1f MiB".format(runtime.javaHeapUsedMb, runtime.nativePssMb))
        SettingLine("Snapshots", runtime.bridgeSnapshotCount.toString())
        SettingLine("Refresh diagnostics", "↻", refresh)
        if (BuildConfig.ENABLE_DEBUG_SIMULATOR) {
            PreferenceToggle("Loopback Sony simulator", state.form.useDebugSimulator,
                state.serviceState == com.reticle.app.model.ForegroundServiceState.STOPPED, toggleSimulator)
            state.diagnosticEntries.takeLast(8).forEach { entry ->
                Text("[${entry.level}] ${entry.tag}  ${entry.message}", Modifier.padding(9.dp),
                    fontSize = 12.sp, color = colors.secondaryInk)
            }
        }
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

@Composable
fun HistoryScreen(entries: List<HistoryEntry>, back: () -> Unit) {
    val colors = LocalReticleColors.current
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()
        .navigationBarsPadding().padding(horizontal = 22.dp, vertical = 16.dp)) {
        SettingsHeading("History", back)
        if (entries.isEmpty()) {
            Text("Finished sessions will appear here.", Modifier.padding(9.dp), color = colors.secondaryInk)
        } else {
            SectionCaption("Last 100 sessions")
            LazyColumn {
                items(entries, key = { it.id }) { run ->
                    var expanded by remember { mutableStateOf(false) }
                    val mode = run.interval?.let { "Interval · ${it}s" } ?: "Immediate"
                    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(9.dp)) {
                        Text(date.format(Date(run.startMs)) + if (run.simulated) " · Simulator" else "",
                            color = colors.secondaryInk, fontSize = 12.sp)
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${run.finalized} / ${run.target} frames", color = colors.ink, fontSize = 19.sp)
                            Text(formatMmSs((run.durationMs / 1000L).toDouble()), color = colors.ink, fontSize = 19.sp)
                        }
                        Text("$mode · " + (if (run.completed) "Completed" else "Terminated") +
                            if (expanded) "  −" else "  +", color = colors.secondaryInk, fontSize = 13.sp)
                    }
                    if (expanded) {
                        SettingLine("Acknowledged", run.acknowledged.toString())
                        SettingLine("Failed", run.failed.toString())
                        SettingLine("Ambiguous", run.ambiguous.toString())
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.ink.copy(alpha = .08f)))
                }
            }
        }
    }
}
