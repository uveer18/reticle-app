package com.reticle.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.ColorUtils
import com.reticle.app.BuildConfig
import com.reticle.app.model.AccentMode
import com.reticle.app.model.AppearancePreferences
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.ThemeMode
import com.reticle.app.service.HistoryEntry
import com.reticle.app.ui.components.ReticleAnimatedCheck
import com.reticle.app.ui.components.ReticleHorizontalSlider
import com.reticle.app.ui.components.ReticlePillRow
import com.reticle.app.ui.components.ReticleSwitch
import com.reticle.app.ui.components.ReticleTextAction
import com.reticle.app.ui.components.controlFocus
import com.reticle.app.ui.components.rememberReticleHaptics
import com.reticle.app.ui.theme.LocalMotionEnabled
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily
import com.reticle.app.ui.theme.ReticleRed
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    preferences: AppearancePreferences,
    onOpenAppearance: () -> Unit = {},
    onSelectTheme: (ThemeMode) -> Unit = {},
    onToggleMotion: (Boolean) -> Unit,
    onToggleHaptics: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sessionActive: Boolean = false,
    autoQueue: Boolean = preferences.autoQueue,
    useDebugSimulator: Boolean = false,
    onToggleDebugSimulator: (Boolean) -> Unit = {},
    onQueue: (Boolean) -> Unit = {},
    onKeep: (Boolean) -> Unit = {},
    onAccent: (AccentMode) -> Unit = {},
    onCustom: () -> Unit = {},
    onReplay: () -> Unit = {},
    onDiagnostics: () -> Unit = {},
    onHistory: () -> Unit = {},
) {
    val colors = LocalReticleColors.current
    val motionEnabled = LocalMotionEnabled.current
    val haptics = rememberReticleHaptics()
    var appearanceExpanded by remember { mutableStateOf(false) }

    val chevronRotation by animateFloatAsState(
        targetValue = if (appearanceExpanded) 90f else 0f,
        animationSpec = tween(durationMillis = if (motionEnabled) 200 else 0),
        label = "appearance chevron",
    )

    val themeSummary = when (preferences.themeMode) {
        ThemeMode.SYSTEM -> "System"
        ThemeMode.LIGHT -> "Light"
        ThemeMode.DARK -> "Dark"
    }

    Column(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
        SettingsHeading("Settings", onBack)

        // Expandable Appearance section (Theme / Dark mode options + Accent completely inside Settings)
        Row(
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .controlFocus(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) {
                    haptics.button()
                    appearanceExpanded = !appearanceExpanded
                }
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Appearance",
                Modifier.weight(1f),
                fontSize = 15.sp,
                color = colors.ink,
                fontWeight = FontWeight.Medium,
            )
            Text(
                themeSummary,
                color = colors.secondaryInk,
                fontSize = 13.sp,
                modifier = Modifier.padding(end = 10.dp),
            )
            Text(
                "›",
                color = colors.secondaryInk,
                fontSize = 21.sp,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
            )
        }

        val expandDuration = if (motionEnabled) 210 else 0
        AnimatedVisibility(
            visible = appearanceExpanded,
            enter = expandVertically(tween(expandDuration)) + fadeIn(tween(expandDuration)),
            exit = shrinkVertically(tween(expandDuration)) + fadeOut(tween(if (motionEnabled) 140 else 0)),
        ) {
            Column(Modifier.padding(bottom = 8.dp)) {
                Text(
                    "THEME",
                    Modifier.padding(start = 9.dp, top = 4.dp, bottom = 8.dp),
                    color = colors.secondaryInk,
                    fontSize = 11.sp,
                    letterSpacing = 1.1.sp,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        ThemeMode.SYSTEM to "System",
                        ThemeMode.LIGHT to "Light",
                        ThemeMode.DARK to "Dark",
                    ).forEach { (mode, label) ->
                        val selected = preferences.themeMode == mode
                        val shape = RoundedCornerShape(12.dp)
                        Box(
                            Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .controlFocus(shape)
                                .clip(shape)
                                .background(if (selected) colors.ink else colors.surfaceRow)
                                .clickable(role = Role.RadioButton) {
                                    haptics.toggle(true)
                                    onSelectTheme(mode)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (selected) colors.background else colors.ink,
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                Text(
                    "ACCENT",
                    Modifier.padding(start = 9.dp, top = 14.dp, bottom = 6.dp),
                    color = colors.secondaryInk,
                    fontSize = 11.sp,
                    letterSpacing = 1.1.sp,
                )
                val context = LocalContext.current
                val material = if (colors.isDark) {
                    androidx.compose.material3.dynamicDarkColorScheme(context)
                } else {
                    androidx.compose.material3.dynamicLightColorScheme(context)
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        Triple(AccentMode.DEFAULT, "Default", ReticleRed),
                        Triple(AccentMode.MATERIAL_YOU, "Material You", material.primary),
                        Triple(AccentMode.CUSTOM, "Custom", Color(preferences.customAccentArgb)),
                    ).forEach { (id, name, color) ->
                        val selected = preferences.accentMode == id
                        Column(
                            Modifier
                                .weight(1f)
                                .controlFocus(RoundedCornerShape(14.dp))
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) {
                                    haptics.button()
                                    if (id == AccentMode.CUSTOM) onCustom() else onAccent(id)
                                }
                                .padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .then(if (selected) Modifier.border(1.5.dp, colors.ink, CircleShape) else Modifier),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(34.dp).background(color, CircleShape))
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                name,
                                color = if (selected) colors.ink else colors.secondaryInk,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                if (preferences.accentMode == AccentMode.CUSTOM) {
                    SettingLine("Accent color", formatHexRgb(preferences.customAccentArgb), onCustom)
                }
            }
        }

        PreferenceToggle("Reduce motion", !preferences.motionEnabled) { onToggleMotion(!it) }
        PreferenceToggle("Haptics", preferences.hapticsEnabled, change = onToggleHaptics)
        SettingLine("Replay introduction", "›", onReplay, !sessionActive)

        SectionCaption("Capture")
        PreferenceToggle("Auto-queue immediate shots", autoQueue, !sessionActive, onQueue)
        PreferenceToggle("Keep details expanded", preferences.keepDetailsExpanded, change = onKeep)
        SettingLine("History", "›", onHistory)

        if (BuildConfig.ENABLE_DEBUG_SIMULATOR) {
            SectionCaption("Debug")
            PreferenceToggle(
                title = "Debug Sony simulator",
                checked = useDebugSimulator,
                enabled = !sessionActive,
                change = onToggleDebugSimulator,
            )
        }

        SectionCaption("About")
        SettingLine("Diagnostics", "›", onDiagnostics)
        Column(Modifier.padding(horizontal = 9.dp, vertical = 18.dp)) {
            Text(
                "Reticle",
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-1).sp,
                color = colors.ink,
            )
            Text(
                "A wireless intervalometer for Sony cameras. Set a shooting interval, adjust camera settings and review each sequence from your phone.",
                Modifier.padding(vertical = 10.dp),
                fontSize = 14.sp,
                lineHeight = 21.sp,
                color = colors.secondaryInk,
            )
            Text("Created by Udayveer Singh", fontWeight = FontWeight.Medium, fontSize = 14.sp, color = colors.ink)
            Text(
                "Version ${BuildConfig.VERSION_NAME}",
                Modifier.padding(top = 5.dp),
                fontSize = 12.sp,
                color = colors.secondaryInk,
            )
        }
    }
}

/**
 * Consistent compact left-aligned header shared by Settings, Shooting controls,
 * Diagnostics, History, Appearance, and Custom accent.
 */
@Composable
internal fun SettingsHeading(
    title: String,
    back: () -> Unit,
    subtitle: String? = null,
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .defaultMinSize(minWidth = 34.dp, minHeight = 48.dp)
                    .controlFocus(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) {
                        haptics.button()
                        back()
                    }
                    .padding(start = 9.dp, end = 6.dp)
                    .semantics { contentDescription = "Back" },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text("‹", fontSize = 23.sp, color = colors.ink)
            }
            Text(
                title,
                fontSize = 21.sp,
                fontWeight = FontWeight(550),
                color = colors.ink,
                letterSpacing = (-0.6).sp,
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                Modifier.padding(start = 9.dp, top = 2.dp),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = colors.secondaryInk,
            )
        }
    }
}

@Composable
internal fun SectionCaption(title: String) {
    Text(
        title.uppercase(),
        Modifier.padding(start = 9.dp, top = 19.dp, bottom = 8.dp),
        color = LocalReticleColors.current.secondaryInk,
        fontSize = 11.sp,
        letterSpacing = 1.1.sp,
    )
}

@Composable
internal fun SettingLine(
    title: String,
    value: String,
    action: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .then(
                if (action != null) {
                    Modifier
                        .controlFocus(RoundedCornerShape(12.dp))
                        .clickable(enabled = enabled, role = Role.Button) {
                            haptics.button()
                            action()
                        }
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f), color = if (enabled) colors.ink else colors.secondaryInk, fontSize = 15.sp)
        Text(value, color = colors.secondaryInk, fontSize = if (value == "›") 22.sp else 13.sp)
    }
}

@Composable
private fun PreferenceToggle(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    change: (Boolean) -> Unit,
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    Row(
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .controlFocus(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Switch) {
                val next = !checked
                haptics.toggle(next)
                change(next)
            }
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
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
        SettingLine(
            "Permission",
            if (notifications.notificationsPermitted) "Granted" else "Request ›",
            if (notifications.notificationsPermitted) null else requestPermission,
        )
        SettingLine("Live Updates", if (notifications.promotedNotificationsPermitted) "Permitted" else "Fallback")
        SectionCaption("Debug")
        SettingLine("Heap / PSS", "%.1f / %.1f MiB".format(runtime.javaHeapUsedMb, runtime.nativePssMb))
        SettingLine("Snapshots", runtime.bridgeSnapshotCount.toString())
        SettingLine("Refresh diagnostics", "↻", refresh)
        if (BuildConfig.ENABLE_DEBUG_SIMULATOR) {
            PreferenceToggle(
                "Loopback Sony simulator",
                state.form.useDebugSimulator,
                state.serviceState == ForegroundServiceState.STOPPED,
                toggleSimulator,
            )
            state.diagnosticEntries.takeLast(8).forEach { entry ->
                Text(
                    "[${entry.level}] ${entry.tag}  ${entry.message}",
                    Modifier.padding(9.dp),
                    fontSize = 12.sp,
                    color = colors.secondaryInk,
                )
            }
        }
    }
}

/**
 * `26 · Appearance` preview composable (kept for preview catalog compatibility;
 * live Settings presents Appearance inline via the expandable section in [SettingsScreen]).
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
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
        SettingsHeading("Appearance", onBack)

        Text(
            text = "Theme",
            modifier = Modifier.padding(start = 9.dp),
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
            modifier = Modifier.padding(start = 9.dp),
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
 * Standard 2D full-spectrum gradient picker:
 * - Horizontal axis: full 360° Hue spectrum (every color)
 * - Vertical axis: Luminance / Lightness (bright light at top -> vivid mid -> deep dark at bottom)
 * - Saturation slider underneath + live color swatch & validated `#RRGGBB` hex input
 * Apply commits once; Back/Cancel discards uncommitted changes.
 */
@Composable
fun CustomAccentScreen(
    initialColorArgb: Int,
    onApply: (Int) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    val initialHsl = remember(initialColorArgb) {
        FloatArray(3).also { ColorUtils.colorToHSL(initialColorArgb or (0xFF shl 24), it) }
    }

    var hueFraction by remember(initialColorArgb) { mutableFloatStateOf((initialHsl[0] / 360f).coerceIn(0f, 1f)) }
    var satFraction by remember(initialColorArgb) { mutableFloatStateOf(initialHsl[1].coerceIn(0f, 1f)) }
    var lumFraction by remember(initialColorArgb) { mutableFloatStateOf(initialHsl[2].coerceIn(0f, 1f)) }

    val previewArgb = remember(hueFraction, satFraction, lumFraction) {
        ColorUtils.HSLToColor(floatArrayOf(hueFraction * 360f, satFraction, lumFraction))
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
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SettingsHeading(
            title = "Custom accent",
            back = onCancel,
            subtitle = "Drag horizontally for hue, vertically for luminance.",
        )

        Spacer(modifier = Modifier.height(6.dp))

        // Standard 2D full-spectrum Hue (horizontal) × Luminance (vertical) gradient picker
        ColorGradientPad(
            hueFraction = hueFraction,
            satFraction = satFraction,
            lumFraction = lumFraction,
            selectedColor = previewColor,
            onPick = { h, lum ->
                hueFraction = h
                lumFraction = lum
                hexError = false
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(240.dp),
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Saturation control (muted -> vivid)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("SATURATION", color = colors.secondaryInk, fontSize = 11.sp, letterSpacing = 1.1.sp)
            Text(
                "${(satFraction * 100f).roundToInt()}%",
                color = colors.secondaryInk,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        ReticleHorizontalSlider(
            value = satFraction,
            onValueChange = { next ->
                satFraction = next.coerceIn(0f, 1f)
                hexError = false
            },
            contentDescriptionText = "Accent saturation",
            activeColor = previewColor,
            thumbColor = previewColor,
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Live color swatch + validated editable hex readout (`#ED2024`)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceRow)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(previewColor)
                    .border(1.dp, colors.ink.copy(alpha = 0.16f), CircleShape)
                    .semantics { contentDescription = "Selected accent preview ${formatHexRgb(previewArgb)}" },
            )
            BasicTextField(
                value = hexDraft,
                onValueChange = { raw ->
                    val cleaned = raw.uppercase().take(7)
                    hexDraft = cleaned
                    val parsed = parseHexRgb(cleaned)
                    if (parsed != null) {
                        hexError = false
                        val hsl = FloatArray(3)
                        ColorUtils.colorToHSL(parsed, hsl)
                        hueFraction = (hsl[0] / 360f).coerceIn(0f, 1f)
                        satFraction = hsl[1].coerceIn(0f, 1f)
                        lumFraction = hsl[2].coerceIn(0f, 1f)
                    } else {
                        hexError = cleaned.length >= 7
                    }
                },
                singleLine = true,
                textStyle = TextStyle(
                    color = if (hexError) ReticleRed else colors.ink,
                    fontFamily = ReticleFontFamily,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Start,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(previewColor),
                modifier = Modifier
                    .width(96.dp)
                    .semantics { contentDescription = "Hex color code" },
            )
        }

        Spacer(modifier = Modifier.weight(1f, fill = true))
        Spacer(modifier = Modifier.height(16.dp))

        // Apply pill uses the preview color live so the user sees button contrast before committing!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .controlFocus(CircleShape)
                .clip(CircleShape)
                .background(previewColor)
                .clickable(role = Role.Button) {
                    haptics.primaryAction()
                    onApply(previewArgb)
                },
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

@Composable
private fun ColorGradientPad(
    hueFraction: Float,
    satFraction: Float,
    lumFraction: Float,
    selectedColor: Color,
    onPick: (hueFraction: Float, lumFraction: Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var lastBucket by remember { mutableIntStateOf(-1) }

    val hueStops = remember(satFraction) {
        listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f).map { deg ->
            Color(ColorUtils.HSLToColor(floatArrayOf(deg % 360f, satFraction, 0.5f)))
        }
    }

    fun emitOffset(pos: Offset, alwaysTick: Boolean) {
        if (padSize.width <= 0 || padSize.height <= 0) return
        val x = (pos.x / padSize.width.toFloat()).coerceIn(0f, 1f)
        val y = (pos.y / padSize.height.toFloat()).coerceIn(0f, 1f)
        val lum = (1f - y).coerceIn(0.05f, 0.95f)
        val bucket = (x * 18f).roundToInt() * 100 + (lum * 12f).roundToInt()
        if (alwaysTick || bucket != lastBucket) {
            lastBucket = bucket
            haptics.detent()
        }
        onPick(x, lum)
    }

    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .border(1.dp, colors.ink.copy(alpha = 0.14f), shape)
            .onSizeChanged { padSize = it }
            .pointerInput(Unit) {
                detectTapGestures { offset -> emitOffset(offset, alwaysTick = true) }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset -> emitOffset(offset, alwaysTick = true) },
                    onDrag = { change, _ ->
                        change.consume()
                        emitOffset(change.position, alwaysTick = false)
                    },
                )
            }
            .semantics { contentDescription = "Color hue and luminance gradient picker" },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // Horizontal full-spectrum hue gradient
            drawRect(brush = Brush.horizontalGradient(hueStops))
            // Vertical luminance gradient: top = white (luminance 1.0), middle = pure hue (0.5), bottom = black (0.0)
            drawRect(
                brush = Brush.verticalGradient(
                    0.0f to Color.White,
                    0.5f to Color.Transparent,
                    1.0f to Color.Black,
                ),
            )
            // Draggable reticle selector cursor
            val cx = (hueFraction.coerceIn(0f, 1f) * size.width)
            val cy = ((1f - lumFraction.coerceIn(0f, 1f)) * size.height)
            val radius = 11.dp.toPx()
            drawCircle(color = selectedColor, radius = radius, center = Offset(cx, cy))
            drawCircle(
                color = Color.White,
                radius = radius,
                center = Offset(cx, cy),
                style = Stroke(width = 2.6.dp.toPx()),
            )
            drawCircle(
                color = Color.Black.copy(alpha = 0.38f),
                radius = radius + 1.4.dp.toPx(),
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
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
    val haptics = rememberReticleHaptics()
    val date = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 22.dp, vertical = 12.dp),
    ) {
        SettingsHeading("History", back)
        if (entries.isEmpty()) {
            Text("Finished sessions will appear here.", Modifier.padding(9.dp), color = colors.secondaryInk)
        } else {
            SectionCaption("Last 100 sessions")
            LazyColumn {
                items(entries, key = { it.id }) { run ->
                    var expanded by remember { mutableStateOf(false) }
                    val mode = run.interval?.let { "Interval · ${it}s" } ?: "Immediate"
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptics.button()
                                expanded = !expanded
                            }
                            .padding(9.dp),
                    ) {
                        Text(
                            date.format(Date(run.startMs)) + if (run.simulated) " · Simulator" else "",
                            color = colors.secondaryInk,
                            fontSize = 12.sp,
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("${run.finalized} / ${run.target} frames", color = colors.ink, fontSize = 19.sp)
                            Text(formatMmSs((run.durationMs / 1000L).toDouble()), color = colors.ink, fontSize = 19.sp)
                        }
                        Text(
                            "$mode · " + (if (run.completed) "Completed" else "Terminated") +
                                if (expanded) "  −" else "  +",
                            color = colors.secondaryInk,
                            fontSize = 13.sp,
                        )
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
