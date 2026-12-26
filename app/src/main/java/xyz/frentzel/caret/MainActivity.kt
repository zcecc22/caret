package xyz.frentzel.caret

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import xyz.frentzel.caret.core.crypto.BiometricAuthException
import xyz.frentzel.caret.ssh.SignPrompt
import xyz.frentzel.caret.ssh.SignRefusal
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.SignatureRefused
import xyz.frentzel.caret.ssh.fido.YubiKeyDiscovery
import xyz.frentzel.caret.ssh.refusalFor
import xyz.frentzel.caret.ui.design.CaretTheme

/** A notification was tapped. Not a data class: a second tap for the same Session is a new request. */
internal class OpenSessions(val sessionId: Long?)

class MainActivity : ComponentActivity() {
    companion object {
        /** Set on the notification's PendingIntent by buildNotification - see [handleIntent]. */
        const val EXTRA_OPEN_SESSIONS = "xyz.frentzel.caret.extra.OPEN_SESSIONS"
        /** The Session a notification is about; without it, whichever was shown last. */
        const val EXTRA_SESSION_ID = "xyz.frentzel.caret.extra.SESSION_ID"
        private const val TAG = "MainActivity"
    }

    private val notificationsAllowed = mutableStateOf(true)

    // Consumed by CaretApp, the only scope the navigation lives in.
    private val openSessionsRequested = mutableStateOf<OpenSessions?>(null)

    // One request for all: two in a row, and Android drops the second without asking.
    private val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        notificationsAllowed.value = areNotificationsAllowed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Recent apps shows an empty card, not the terminal. Android 12 has no such switch.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        // Fresh launches only: a rotation keeps the intent, and would reopen the terminal over Home.
        if (savedInstanceState == null) handleIntent(intent)

        lifecycleScope.launch {
            // USB and NFC discovery run only while an operation waits for a key; see YubiKeyDiscovery.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                appContainer.securityKeyGate.serve(YubiKeyDiscovery(this@MainActivity))
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Before the retries, so that the logins they make find a screen to ask on.
                launch(start = CoroutineStart.UNDISPATCHED) { appContainer.signatureGate.serve(::approveSignature) }
                appContainer.sessionAlerts.requestsSeen()
                appContainer.sessionManager.retryWaiting()
            }
        }

        // Fresh launches only: dismissing the prompt is not a denial, so asking on every recreation
        // brought it back after each fold.
        if (savedInstanceState == null) {
            val missing = startPermissions().filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) requestPermissions.launch(missing.toTypedArray())
        }

        setContent {
            // Selenized Dark is the only theme, so the bar icons are always light.
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
            CaretTheme {
                CaretApp(
                    container = appContainer,
                    openSessionsRequested = openSessionsRequested.value,
                    onSessionsOpened = { openSessionsRequested.value = null },
                    notificationsAllowed = notificationsAllowed.value,
                )
            }
        }
    }

    // Not only in onCreate: the user can come back from system settings having changed it.
    override fun onResume() {
        super.onResume()
        notificationsAllowed.value = areNotificationsAllowed()
    }

    private fun areNotificationsAllowed() = NotificationManagerCompat.from(this).areNotificationsEnabled()

    private suspend fun approveSignature(p: SignPrompt): Boolean =
        // Cancellation propagates: SignatureGate reads a dismissed screen as CANCELLED, not as the
        // user declining. Every other failure is logged with its code and refused for what it was.
        try {
            appContainer.biometricGate.authenticate(
                this,
                p.title,
                p.subtitle,
                description = p.description,
                unlocks = p.unlocks,
            )
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: BiometricAuthException) {
            Log.w(TAG, "signature prompt refused: error ${e.errorCode} (${e.message})")
            throw SignatureRefused(refusalFor(e.errorCode))
        } catch (e: Exception) {
            Log.w(TAG, "signature prompt failed", e)
            throw SignatureRefused(SignRefusal.UNAVAILABLE)
        }

    // MainActivity is launchMode="singleTop" (see the manifest), so tapping the notification while
    // the app is already running redelivers here instead of creating a second instance.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Cold start (via [onCreate]) and warm relaunch (via [onNewIntent]) both funnel through here. */
    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SESSIONS, false) == true) {
            openSessionsRequested.value = OpenSessions(intent.getLongExtra(EXTRA_SESSION_ID, 0).takeIf { it > 0 })
        }
    }
}

/**
 * What to ask for on a first start.
 *
 * - The local network, from API 37: without the grant, connecting to an address on it (most servers
 *   people use Caret for) silently times out instead of failing. The user picks every host, so
 *   asking up front is fair.
 * - Notifications, from API 33: sessions work either way, and a denial only means the ones in the
 *   background are less visible, which Home's banner says.
 */
private fun startPermissions(): List<String> = buildList {
    if (Build.VERSION.SDK_INT >= 37) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
}
