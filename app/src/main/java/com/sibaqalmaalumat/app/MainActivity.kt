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

    // Deep links (SPEC §4): sibaqalmaalumat://room?code=XXXXXX joins a
    // friend room; sibaqalmaalumat://ghost?d=... starts a ghost race;
    // sibaqalmaalumat://auth-callback finishes Google sign-in. The inbox
    // is observable so links tapped while the app is already running
    // (singleTask -> onNewIntent) reach the NavGraph too.
    private val deepLinks = DeepLinkInbox()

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
        handleDeepLink(intent)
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
                    deepLinkRequest = deepLinks.request,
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

    /**
     * Warm intent (singleTask): the running activity is brought to the
     * front with the new intent instead of a second onCreate. Handle
     * both arrivals: a reminder tap sets its destination, and a deep
     * link tapped while the app runs still joins its room.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingDestination = intent.getStringExtra(
            com.sibaqalmaalumat.app.work.ReminderWorker.EXTRA_DESTINATION,
        )
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val authCallback = deepLinks.handle(intent?.data) ?: return
        val container = (application as SibaqApp).container
        container.scope.launch {
            container.auth.handleAuthCallback(authCallback)
        }
    }
}
