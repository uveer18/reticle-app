package com.reticle.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.reticle.app.model.InterruptedSessionProjection
import com.reticle.app.model.ResumeChecksProjection
import com.reticle.app.ui.components.ReticleAnimatedCheck
import com.reticle.app.ui.components.ReticleBackHeader
import com.reticle.app.ui.components.ReticlePillRow
import com.reticle.app.ui.components.ReticlePrimaryPillButton
import com.reticle.app.ui.components.ReticleTextAction
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleFontFamily

/**
 * `22 · Interrupted session`:
 * Consumes a read-only [InterruptedSessionProjection] from Phase 3B journal owner.
 * Never auto-continues or implements persistence inside the UI.
 */
@Composable
fun InterruptedSessionScreen(
    projection: InterruptedSessionProjection,
    onReviewSession: () -> Unit,
    onDiscardSession: () -> Unit,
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
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ReticleBackHeader(
            title = "Session interrupted",
            subtitle = "${projection.finalized} of ${projection.targetFrames} frames finalized.",
            onBack = onBack,
        )

        Spacer(modifier = Modifier.height(26.dp))

        StatRow("Acknowledged", projection.acknowledged)
        Spacer(modifier = Modifier.height(10.dp))
        StatRow("Failed", projection.failed)
        Spacer(modifier = Modifier.height(10.dp))
        StatRow("Uncertain", projection.ambiguous)
        Spacer(modifier = Modifier.height(10.dp))
        StatRow("Remaining", projection.remaining)

        Spacer(modifier = Modifier.weight(1f))

        if (projection.remaining > 0) {
            ReticlePrimaryPillButton(
                text = "Review session",
                onClick = onReviewSession,
            )
            Spacer(modifier = Modifier.height(6.dp))
            ReticleTextAction(
                text = "Discard session",
                onClick = onDiscardSession,
            )
        } else {
            // Suppress Continue / Review if no eligible remaining frames exist.
            ReticlePrimaryPillButton(
                text = "Discard session",
                onClick = onDiscardSession,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
    }
}

@Composable
private fun StatRow(label: String, count: Int) {
    val colors = LocalReticleColors.current
    ReticlePillRow(onClick = null) {
        Text(
            text = label,
            color = colors.ink,
            fontFamily = ReticleFontFamily,
            fontSize = 16.sp,
        )
        Text(
            text = count.toString(),
            color = colors.secondaryInk,
            fontFamily = ReticleFontFamily,
            fontSize = 16.sp,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

/**
 * `23 · Resume checks`:
 * Requires matching camera identity (UDN), fresh readiness, and re-confirmed RAW
 * in the camera menu before enabling explicit Continue for remaining frames.
 */
@Composable
fun ResumeChecksScreen(
    projection: InterruptedSessionProjection,
    checks: ResumeChecksProjection,
    onOpenCameraMenu: () -> Unit,
    onContinueRemaining: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
    val canContinue = checks.canContinue && projection.remaining > 0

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
            title = "Resume checks",
            subtitle = "Uncertain frames will be skipped.",
            onBack = onBack,
        )

        Spacer(modifier = Modifier.height(26.dp))

        ReticlePillRow(onClick = null) {
            Text(
                text = "Same ${projection.cameraLabel}",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            ReticleAnimatedCheck(checked = checks.sameCameraVerified)
        }
        Spacer(modifier = Modifier.height(12.dp))
        ReticlePillRow(onClick = null) {
            Text(
                text = "Camera ready",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            ReticleAnimatedCheck(checked = checks.cameraReady)
        }
        Spacer(modifier = Modifier.height(12.dp))
        ReticlePillRow(onClick = onOpenCameraMenu) {
            Text(
                text = "Camera menu",
                color = colors.ink,
                fontFamily = ReticleFontFamily,
                fontSize = 16.sp,
            )
            Text(
                text = if (checks.rawConfirmed) "${checks.cameraMenuLabel} ✓" else "${checks.cameraMenuLabel} ›",
                color = if (checks.rawConfirmed) colors.accent else colors.secondaryInk,
                fontFamily = ReticleFontFamily,
                fontSize = 15.sp,
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        if (projection.remaining > 0) {
            ReticlePrimaryPillButton(
                text = "Continue ${projection.remaining} frames",
                enabled = canContinue,
                onClick = onContinueRemaining,
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
        ReticleTextAction(
            text = "Back",
            onClick = onBack,
        )
        Spacer(modifier = Modifier.height(14.dp))
    }
}

/**
 * `24 · Discard confirmation`:
 * Closes the interrupted session through the journal owner without erasing
 * unresolved history.
 */
@Composable
fun DiscardConfirmationScreen(
    projection: InterruptedSessionProjection,
    onConfirmDiscard: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalReticleColors.current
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
            title = "Discard session?",
            subtitle = "${projection.remaining} frames will remain unattempted.\nPhotos on the camera are unaffected.",
            onBack = onCancel,
        )

        Spacer(modifier = Modifier.weight(1f))

        ReticlePrimaryPillButton(
            text = "Discard session",
            onClick = onConfirmDiscard,
        )
        Spacer(modifier = Modifier.height(6.dp))
        ReticleTextAction(
            text = "Cancel",
            onClick = onCancel,
        )
        Spacer(modifier = Modifier.height(14.dp))
    }
}
