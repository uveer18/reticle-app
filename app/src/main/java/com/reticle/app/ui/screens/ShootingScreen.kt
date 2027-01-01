package com.reticle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.bridge.ShootingControls
import com.reticle.app.ui.components.MechanicalWheel
import com.reticle.app.ui.components.ReticlePrimaryPillButton
import com.reticle.app.ui.components.controlFocus
import com.reticle.app.ui.components.rememberReticleHaptics
import com.reticle.app.ui.theme.LocalReticleColors

@Composable
internal fun ShootingScreen(
    controls: ShootingControls,
    ready: Boolean,
    request: (String?, String?) -> Unit,
    back: () -> Unit,
    modelName: String = "",
) {
    val colors = LocalReticleColors.current
    val haptics = rememberReticleHaptics()
    var selected by remember { mutableStateOf<String?>(null) }
    val row = controls.rows.firstOrNull { it.key == selected } ?: controls.rows.firstOrNull()
    val alpha7ii = modelName.contains("ILCE-7M2", ignoreCase = true)
    val showMonitorHelp = controls.rows.none { it.key == "monitor" || it.key == "finder" }
    val showReviewHelp = controls.rows.none { it.key == "review" }
    val rowsScroll = rememberLazyListState()
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()
        .padding(horizontal = 22.dp, vertical = 12.dp)) {
        SettingsHeading("Shooting controls", back)
        if (!ready || controls.busy || row == null) {
            Text(when {
                !ready -> "Controls are available when the camera is connected and idle."
                controls.busy -> "Checking camera settings…"
                else -> controls.error ?: "No adjustable settings in this camera mode."
            }, Modifier.padding(9.dp), fontSize = 15.sp, color = colors.secondaryInk)
            if (ready && !controls.busy) SettingLine("Refresh", "↻", { request(null, null) })
            if (ready && !controls.busy) DisplayHelp(alpha7ii, showMonitorHelp, showReviewHelp)
            return@Column
        }
        controls.error?.let { Text(it, Modifier.padding(9.dp), color = colors.accent, fontSize = 13.sp) }
        // Recreate wheel physics when the camera changes modes or returns a different candidate set.
        key(row) {
            val choices = remember(row) {
                if (row.value in row.options) row.options else listOf(row.value) + row.options
            }
            val current = choices.indexOf(row.value)
            var draft by remember { mutableIntStateOf(current) }
            var moving by remember { mutableStateOf(false) }
            var epoch by remember { mutableIntStateOf(1) }
            var allValues by remember { mutableStateOf(false) }
            val choicesScroll = rememberLazyListState(current)
            val dirty = draft != current
            androidx.activity.compose.BackHandler(enabled = allValues || dirty) {
                if (allValues) allValues = false else draft = current
            }
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxHeight < 390.dp
                @Composable fun dial() {
                    Box(
                        Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        MechanicalWheel(
                            wheelId = "shoot_${row.key}", label = row.title, selectedIndex = draft,
                            minIndex = 0, maxIndex = choices.lastIndex, formatValue = choices::get,
                            activeWheelId = "shoot_${row.key}",
                            previewEpoch = epoch, enabled = choices.size > 1,
                            onActivate = { epoch++ }, onMovingChange = { moving = it },
                            onCommitIndex = { draft = it; allValues = false }, literalOptions = true,
                            modifier = Modifier.fillMaxWidth(0.90f),
                        )
                    }
                    // Fixed 56 dp slot prevents any vertical layout shift when toggling between All values and Cancel/Apply.
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (dirty) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .width(90.dp)
                                        .height(48.dp)
                                        .controlFocus(RoundedCornerShape(14.dp))
                                        .clickable(enabled = !moving) {
                                            haptics.button()
                                            draft = current
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("Cancel", color = colors.secondaryInk)
                                }
                                ReticlePrimaryPillButton(
                                    "Apply",
                                    { request(row.key, choices[draft]) },
                                    Modifier.weight(1f).height(48.dp),
                                    enabled = !moving,
                                )
                            }
                        } else {
                            SettingLine(
                                if (allValues) "Camera settings" else "All values",
                                if (allValues) "‹" else "${row.options.size}  ›",
                                { allValues = !allValues },
                                !moving,
                            )
                        }
                    }
                    // Visual section divider (hr) clearly separating active dial controls from the option list below
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 9.dp, vertical = 8.dp)
                            .height(1.dp)
                            .background(colors.ink.copy(alpha = 0.14f)),
                    )
                }
                @Composable fun options(modifier: Modifier) {
                    if (allValues) {
                        Column(modifier) {
                            SectionCaption("Select ${row.title}")
                            LazyColumn(Modifier.weight(1f), state = choicesScroll) {
                                itemsIndexed(choices) { index, value ->
                                    val isSelected = index == draft
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 54.dp)
                                            .controlFocus(RoundedCornerShape(12.dp))
                                            .clickable(enabled = !moving) {
                                                haptics.button()
                                                draft = index
                                                allValues = false
                                            }
                                            .padding(horizontal = 9.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            value,
                                            Modifier.weight(1f),
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) colors.accent else colors.ink,
                                        )
                                        if (isSelected) {
                                            Text(
                                                "✓",
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.accent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Column(modifier) {
                            SectionCaption("Camera settings")
                            LazyColumn(Modifier.weight(1f), state = rowsScroll) {
                                items(controls.rows, key = { it.key }) { setting ->
                                    val active = setting.key == row.key
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 54.dp)
                                            .controlFocus(RoundedCornerShape(12.dp))
                                            .clickable(enabled = !moving && !dirty) {
                                                haptics.button()
                                                selected = setting.key
                                            }
                                            .padding(horizontal = 9.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            setting.title,
                                            Modifier.weight(1f),
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (active) colors.accent else colors.ink,
                                        )
                                        Text(
                                            setting.value,
                                            Modifier.widthIn(max = 135.dp),
                                            color = colors.secondaryInk,
                                            fontSize = 14.sp,
                                        )
                                    }
                                }
                                item { SettingLine("Refresh", "↻", { request(null, null) }, !moving && !dirty) }
                                item {
                                    if (showMonitorHelp || showReviewHelp) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 9.dp, vertical = 8.dp)
                                                .height(1.dp)
                                                .background(colors.ink.copy(alpha = 0.12f)),
                                        )
                                    }
                                    DisplayHelp(alpha7ii, showMonitorHelp, showReviewHelp)
                                }
                            }
                        }
                    }
                }
                if (wide) {
                    Row {
                        Column(Modifier.weight(1f)) { dial() }
                        options(Modifier.weight(1f))
                    }
                } else {
                    Column {
                        dial()
                        Spacer(Modifier.height(8.dp))
                        options(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DisplayHelp(alpha7ii: Boolean, monitor: Boolean, review: Boolean) {
    if (!monitor && !review) return
    val colors = LocalReticleColors.current
    SectionCaption("On the camera")
    Column(Modifier.padding(9.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("These controls are unavailable over Wi-Fi.", color = colors.secondaryInk, fontSize = 13.sp)
        if (monitor) Text(if (alpha7ii) "Screen off · Custom Settings → FINDER/MONITOR → Viewfinder"
            else "Turn off the rear screen using the camera’s monitor settings.",
            color = colors.ink, fontSize = 14.sp)
        if (review) Text(if (alpha7ii) "Preview off · Custom Settings → Auto Review → Off"
            else "Turn off image review in the camera settings.",
            color = colors.ink, fontSize = 14.sp)
    }
}
