package com.reticle.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.app.UiModeManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import com.reticle.app.model.ThemeMode
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.reticle.app.notification.SessionNotificationController
import com.reticle.app.service.CaptureForegroundService
import com.reticle.app.ui.theme.LocalReticleColors
import com.reticle.app.ui.theme.ReticleTheme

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
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)

        setContent {
            val preferences by viewModel.preferences.collectAsStateWithLifecycle()
            val form by viewModel.form.collectAsStateWithLifecycle()
            val notifStatus by viewModel.notificationStatus.collectAsStateWithLifecycle()

            ReticleTheme(preferences = preferences) {
                val palette = LocalReticleColors.current
                // Match Android's next cold-start splash to the saved app theme.
                LaunchedEffect(preferences.themeMode) {
                    val mode = when (preferences.themeMode) {
                        ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
                        ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                        ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    }
                    getSystemService(UiModeManager::class.java)?.setApplicationNightMode(mode)
                }
                LaunchedEffect(palette.isDark) {
                    window.setBackgroundDrawable(ColorDrawable(palette.background.toArgb()))
                    val isDark = palette.isDark
                    val barStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                }

                val permanentlyDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !notifStatus.notificationsPermitted &&
                    form.notificationPermissionPrompted &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)

                ReticleRoute(
                    viewModel = viewModel,
                    notificationPermissionPermanentlyDenied = permanentlyDenied,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenAppSettings = {
                        val settingsIntent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", packageName, null),
                        )
                        startActivity(settingsIntent)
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

    override fun onDestroy() {
        viewModel.onActivityDestroyed(isChangingConfigurations)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == SessionNotificationController.ACTION_OPEN_RECONNECT_FLOW) {
            val sessionId = intent.getStringExtra(CaptureForegroundService.EXTRA_SESSION_ID)
            viewModel.onNotificationReconnectIntent(sessionId)
        }
    }
}
