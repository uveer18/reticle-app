package com.reticle.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import com.reticle.app.ReticleApplication
import com.reticle.app.notification.SessionNotificationController
import com.reticle.app.service.CaptureForegroundService

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var serviceBound = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            serviceBound = true
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBound = false
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshDiagnostics()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ReticleApplication
        handleIncomingIntent(intent)

        setContent {
            MaterialTheme {
                ReticlePrototypeScreen(
                    viewModel = viewModel,
                    nfcSupported = app.nfcPairingHandler.isNfcSupported(this),
                    nfcEnabled = app.nfcPairingHandler.isNfcEnabled(this),
                    onRequestNotificationPermission = {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Bind passively to observe any active session without starting a duplicate service.
        val bindIntent = Intent(this, CaptureForegroundService::class.java)
        bindService(bindIntent, serviceConnection, Context.BIND_AUTO_CREATE)
        viewModel.refreshDiagnostics()
    }

    override fun onResume() {
        super.onResume()
        val app = application as ReticleApplication
        app.nfcPairingHandler.enableReaderMode(this) { decoded ->
            viewModel.onNfcDecoded(decoded)
        }
    }

    override fun onPause() {
        val app = application as ReticleApplication
        app.nfcPairingHandler.disableReaderMode(this)
        super.onPause()
    }

    override fun onStop() {
        if (serviceBound) {
            try {
                unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
            }
            serviceBound = false
        }
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val app = application as ReticleApplication
        if (intent.action == SessionNotificationController.ACTION_OPEN_RECONNECT_FLOW) {
            val sessionId = intent.getStringExtra(CaptureForegroundService.EXTRA_SESSION_ID)
            viewModel.onNotificationReconnectIntent(sessionId)
            return
        }
        app.nfcPairingHandler.handleNfcIntent(intent)?.let { decoded ->
            viewModel.onNfcDecoded(decoded)
        }
    }
}
