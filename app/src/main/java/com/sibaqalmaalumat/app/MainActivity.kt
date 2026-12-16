package com.sibaqalmaalumat.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sibaqalmaalumat.app.navigation.SibaqNavGraph
import com.sibaqalmaalumat.app.ui.theme.SibaqTheme
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Single Compose host (SPEC §6.2). RTL is Arabic-first via the manifest
 * (supportsRtl=true); the theme follows the saved profile setting.
 */
class MainActivity : ComponentActivity() {

    private var notificationGranted by mutableStateOf(false)

    /** Reminder-notification destination (async/daily/home), consumed by the nav graph. */
    private var pendingDestination by mutableStateOf<String?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationGranted = granted
    }

    /** Apply the saved language (AR/EN) before the first frame (SPEC §3.8). */
    override fun attachBaseContext(newBase: Context) {
        val base = try {
            // Fast synchronous mirror (حزمة E) — no runBlocking DataStore
            // read on the main thread before the first frame.
            val language = com.sibaqalmaalumat.app.data.local.SettingsStore
                .cachedLanguage(newBase)
            val locale = Locale(if (language == "en") "en" else "ar")
            val config = Configuration(newBase.resources.configuration)
            config.setLocale(locale)
            newBase.createConfigurationContext(config)
        } catch (_: Exception) {
            newBase
        }
        super.attachBaseContext(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notificationGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        pendingDestination = intent?.getStringExtra(
            com.sibaqalmaalumat.app.work.ReminderWorker.EXTRA_DESTINATION,
        )
        val container = (application as SibaqApp).container
        // Deep links (SPEC §4): sibaqalmaalumat://room?code=XXXXXX joins a
        // friend room; sibaqalmaalumat://auth-callback finishes Google sign-in.
        val deepLinkUri = intent?.data
        var initialJoinCode: String? = null
        var initialGhostData: String? = null
        if (deepLinkUri != null) {
            when (deepLinkUri.host) {
                "room" -> initialJoinCode = deepLinkUri.getQueryParameter("code")
                "ghost" -> initialGhostData = deepLinkUri.getQueryParameter("d")
                "auth-callback" -> container.scope.launch {
                    container.auth.handleAuthCallback(deepLinkUri.toString())
                }
            }
        }
        // Sounds/haptics follow the saved profile (loaded async; defaults on).
        container.scope.launch {
            val profile = container.profiles.get()
            container.sounds.enabled = profile.soundFx
            container.haptics.enabled = profile.haptics
        }
        setContent {
            // Theme follows the saved setting and updates live (SPEC §3.8).
            val theme by container.settings.theme.collectAsStateWithLifecycle(initialValue = "dark")
            SibaqTheme(theme = theme) {
                SibaqNavGraph(
                    container = container,
                    initialJoinCode = initialJoinCode,
                    initialGhostData = initialGhostData,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    notificationPermissionGranted = notificationGranted,
                    initialDestination = pendingDestination,
                    onDestinationHandled = { pendingDestination = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // singleTask: a reminder tap while the app is open lands here.
        pendingDestination = intent.getStringExtra(
            com.sibaqalmaalumat.app.work.ReminderWorker.EXTRA_DESTINATION,
        )
    }
}
