package com.reticle.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.reticle.app.BuildConfig
import com.reticle.app.model.CaptureMode
import com.reticle.app.model.ConnectionState
import com.reticle.app.model.ForegroundServiceState
import com.reticle.app.model.SessionSnapshot

@Composable
fun ReticlePrototypeScreen(
    viewModel: MainViewModel,
    nfcSupported: Boolean,
    nfcEnabled: Boolean,
    onRequestNotificationPermission: () -> Unit,
) {
    val form by viewModel.form.collectAsState()
    val serviceState by viewModel.serviceState.collectAsState()
    val session by viewModel.sessionSnapshot.collectAsState()
    val connection by viewModel.connectionSnapshot.collectAsState()
    val notifStatus by viewModel.notificationStatus.collectAsState()
    val qrAvail by viewModel.qrAvailability.collectAsState()
    val diagnostics by viewModel.diagnostics.collectAsState()
    val logEntries by viewModel.diagnosticEntries.collectAsState()

    val isSessionActive = serviceState != ForegroundServiceState.STOPPED

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Reticle — Phase 3A Feasibility Prototype",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Service: ${serviceState.name} · Network: ${connection.state.name} · Engine: ${session.engineState}",
                style = MaterialTheme.typography.bodySmall,
            )

            // 1. Notifications & runtime status banner
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("System & Notification Status", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "Notifications: ${if (notifStatus.notificationsPermitted) "Granted" else "Denied"} · " +
                            "Android 16 Live Updates: ${if (notifStatus.android16LiveUpdatesSupported) (if (notifStatus.promotedNotificationsPermitted) "Permitted" else "Disallowed/Fallback") else "N/A (< API 36)"}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = "Last delivery: ${notifStatus.lastDeliveryNote}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!notifStatus.notificationsPermitted) {
                            OutlinedButton(onClick = onRequestNotificationPermission) {
                                Text("Grant Notifications")
                            }
                        }
                        OutlinedButton(onClick = { viewModel.refreshDiagnostics(); viewModel.toggleDiagnostics() }) {
                            Text(if (form.showDiagnostics) "Hide Diagnostics" else "Diagnostics")
                        }
                    }
                    if (form.showDiagnostics) {
                        HorizontalDivider()
                        Text(
                            text = "Python: ${diagnostics.pythonVersion ?: "loading…"} · Reticle: ${diagnostics.engineVersion ?: "-"} · requests: ${diagnostics.requestsVersion ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(
                            text = "Python init: ${diagnostics.pythonInitMs?.let { "${it} ms" } ?: "-"} · " +
                                "Snapshots: ${diagnostics.bridgeSnapshotCount} (${diagnostics.lastBridgeParseMicros} us) · " +
                                "Heap: ${"%.1f".format(diagnostics.javaHeapUsedMb)} MiB · PSS: ${"%.1f".format(diagnostics.nativePssMb)} MiB",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (logEntries.isNotEmpty()) {
                            Text("Recent local logs (bounded, secrets redacted):", fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                            logEntries.takeLast(8).forEach { entry ->
                                Text(
                                    text = "[${entry.level}] ${entry.tag}: ${entry.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }

            // 2. Camera pairing card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. Camera Pairing", fontWeight = FontWeight.SemiBold)

                    if (BuildConfig.ENABLE_DEBUG_SIMULATOR) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Debug Sony HTTP Simulator", fontWeight = FontWeight.Medium)
                                Text(
                                    "Offline loopback double (debug builds only; never actuates physical camera)",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = form.useDebugSimulator,
                                enabled = !isSessionActive,
                                onCheckedChange = viewModel::toggleDebugSimulator,
                            )
                        }
                    }

                    if (!form.useDebugSimulator) {
                        OutlinedTextField(
                            value = form.ssidInput,
                            onValueChange = viewModel::updateSsid,
                            label = { Text("Camera Wi-Fi SSID (e.g. DIRECT-xxxx:ILCE-7M2)") },
                            singleLine = true,
                            enabled = !isSessionActive,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = form.passwordInput,
                            onValueChange = viewModel::updatePassword,
                            label = { Text("Wi-Fi Password (never logged)") },
                            singleLine = true,
                            enabled = !isSessionActive,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = viewModel::connectManual,
                                enabled = !isSessionActive && connection.state != ConnectionState.CONNECTING,
                            ) {
                                Text("Pair Wi-Fi")
                            }
                            OutlinedButton(
                                onClick = viewModel::scanQrCode,
                                enabled = !isSessionActive,
                            ) {
                                Text("Scan QR (${qrAvail.name})")
                            }
                            if (connection.state != ConnectionState.DISCONNECTED) {
                                OutlinedButton(
                                    onClick = viewModel::abandonPairing,
                                    enabled = !isSessionActive,
                                ) {
                                    Text("Release")
                                }
                            }
                        }
                        Text(
                            text = "NFC pairing: ${
                                when {
                                    !nfcSupported -> "No NFC hardware on device (use Manual / QR)"
                                    !nfcEnabled -> "NFC disabled in system settings"
                                    else -> "Ready — tap Sony camera N-mark while this screen is open (unverified on physical tag until tested)"
                                }
                            }",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Text(
                        text = "Connection: ${connection.state.name} (owner=${connection.owner.name}, gen=${connection.generation}, ip=${connection.localIpv4 ?: "-"})",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    connection.lastError?.let { err ->
                        Text(text = "Network note: $err", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    form.fallbackToManualNotice?.let { notice ->
                        Text(text = notice, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    form.pairingBanner?.let { banner ->
                        Text(text = banner, style = MaterialTheme.typography.bodySmall)
                    }

                    if (connection.state == ConnectionState.BOUND || form.useDebugSimulator) {
                        OutlinedButton(
                            onClick = { viewModel.discoverAndVerifyCamera() },
                            enabled = !form.isDiscovering && !isSessionActive,
                        ) {
                            Text(if (form.isDiscovering) "Verifying camera…" else "Re-verify Camera Readiness")
                        }
                    }

                    form.discoveryResult?.let { disc ->
                        HorizontalDivider()
                        if (disc.ok) {
                            Text(
                                text = "Camera: ${disc.modelName ?: disc.applicationName ?: "Sony"} · Status: ${disc.cameraStatus} · Ready: ${disc.readyForCapture}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "Endpoint: ${disc.endpoint} · UDN: ${disc.udn ?: "none"} · Storage: ${disc.storageStatus ?: "unknown"} · RAW API: ${disc.rawValidationStatus ?: "-"}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            disc.criticalIntervention?.let { crit ->
                                Text("Critical storage fault: $crit", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                        } else {
                            Text("Verification failed: ${disc.error}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            // 3. Session configuration card
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("2. Session Configuration", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.updateMode(CaptureMode.INTERVAL) },
                            enabled = !isSessionActive,
                            colors = if (form.mode == CaptureMode.INTERVAL) {
                                ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                        ) {
                            Text("Interval Mode")
                        }
                        OutlinedButton(
                            onClick = { viewModel.updateMode(CaptureMode.IMMEDIATE) },
                            enabled = !isSessionActive,
                            colors = if (form.mode == CaptureMode.IMMEDIATE) {
                                ButtonDefaults.outlinedButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                ButtonDefaults.outlinedButtonColors()
                            },
                        ) {
                            Text("Immediate Mode")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = form.targetFramesInput,
                            onValueChange = viewModel::updateTargetFrames,
                            label = { Text("Frames (1..9999)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            enabled = !isSessionActive,
                            modifier = Modifier.weight(1f),
                        )
                        if (form.mode == CaptureMode.INTERVAL) {
                            OutlinedTextField(
                                value = form.intervalSecondsInput,
                                onValueChange = viewModel::updateIntervalSeconds,
                                label = { Text("Interval (s)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                enabled = !isSessionActive,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    if (form.mode == CaptureMode.IMMEDIATE) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = form.autoRefillImmediate,
                                enabled = !isSessionActive,
                                onCheckedChange = viewModel::updateAutoRefillImmediate,
                            )
                            Text("Auto-queue immediate frames (up to count)", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = form.rawConfirmedOnCamera,
                            enabled = !isSessionActive,
                            onCheckedChange = viewModel::updateRawConfirmed,
                        )
                        Text(
                            "Confirm RAW is configured on camera (required on Sony A7 II SR/4.30)",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = viewModel::startCaptureSession,
                            enabled = !isSessionActive && (connection.state == ConnectionState.BOUND || form.useDebugSimulator),
                        ) {
                            Text("Start Capture")
                        }
                        Button(
                            onClick = viewModel::stopCaptureSession,
                            enabled = isSessionActive,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text("Stop")
                        }
                        if (isSessionActive && form.mode == CaptureMode.IMMEDIATE && !form.autoRefillImmediate) {
                            OutlinedButton(onClick = viewModel::triggerImmediateShot) {
                                Text("Queue Shot")
                            }
                        }
                    }
                }
            }

            // 4. Live session progress & intervention card
            if (session.sessionId.isNotEmpty()) {
                SessionProgressCard(
                    session = session,
                    onReconnect = viewModel::authorizeReconnect,
                    onTerminate = viewModel::authorizeTerminate,
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SessionProgressCard(
    session: SessionSnapshot,
    onReconnect: () -> Unit,
    onTerminate: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val simTag = if (session.isSimulated) " [SIMULATED]" else ""
            Text(
                text = "3. Session ${session.sessionId}$simTag — ${session.sessionState}",
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "Engine: ${session.engineState} · Scheduler: ${session.schedulerState} · Recovery: ${session.recoveryState}",
                style = MaterialTheme.typography.bodySmall,
            )

            val target = maxOf(1, session.targetFrames)
            val progress = (session.finalizedFrames.toFloat() / target.toFloat()).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())

            Text(
                text = "Finalized: ${session.finalizedFrames} / ${session.targetFrames}" +
                    (session.currentFrameId?.let { " · Active: $it" } ?: ""),
                fontWeight = FontWeight.Medium,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Acknowledged: ${session.acknowledged}", style = MaterialTheme.typography.bodySmall)
                Text("Failed: ${session.failed}", style = MaterialTheme.typography.bodySmall)
                Text("Ambiguous: ${session.ambiguous}", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                text = "Elapsed: ${"%.1f".format(session.elapsedSeconds)}s" +
                    (session.estimatedRemainingSeconds?.let { " · ETA: ${"%.1f".format(it)}s" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
            )

            if (session.isRecovering) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Automatic recovery in progress (attempt ${session.currentRecoveryAttempt.coerceIn(1, 3)}/3; episode #${session.recoveryEpisodes})",
                        modifier = Modifier.padding(10.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            session.intervention?.let { req ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (req.critical) "Critical Intervention Required" else "User Decision Required",
                            fontWeight = FontWeight.Bold,
                        )
                        Text(text = req.reason, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onReconnect) {
                                Text("Reconnect & Resume")
                            }
                            OutlinedButton(onClick = onTerminate) {
                                Text("Terminate Session")
                            }
                        }
                    }
                }
            }

            session.lastError?.takeIf { !session.isTerminal && session.intervention == null }?.let { err ->
                Text("Last note: $err", style = MaterialTheme.typography.bodySmall)
            }

            session.summary?.let { summary ->
                HorizontalDivider()
                Text("Final Session Summary (${summary.finalState})", fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Finalized ${summary.finalizedFrames}/${summary.targetFrames} " +
                        "(ACK=${summary.acknowledged}, FAILED=${summary.failed}, AMBIGUOUS=${summary.ambiguous})",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "Retries: ${summary.retries} · API calls: ${summary.totalApiRequests} (max/frame=${summary.maxApiRequestsPerFrame}) · " +
                        "Recoveries: ${summary.successfulRecoveries}/${summary.recoveryEpisodes} (attempts=${summary.recoveryAttempts})",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "RAW check: ${summary.rawValidationStatus ?: "N/A"} · Elapsed: ${"%.1f".format(summary.elapsedSeconds)}s" +
                        (summary.terminationReason?.let { " · Reason: $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
