package xyz.frentzel.caret

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.res.painterResource
import xyz.frentzel.caret.ui.design.AlertDialog
import androidx.compose.material3.TextButton
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import xyz.frentzel.caret.core.crypto.BiometricAuthException
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.isBiometricCancellation
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.GroupDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.core.ui.offeredAgentKeys
import xyz.frentzel.caret.core.ui.HostVerificationDialog
import xyz.frentzel.caret.core.ui.KeyboardInteractiveDialog
import xyz.frentzel.caret.core.ui.SecurityKeyDialog
import xyz.frentzel.caret.feature.home.HomeScreen
import xyz.frentzel.caret.feature.host.AddEditHostScreen
import xyz.frentzel.caret.feature.host.deleteHostWithCleanup
import xyz.frentzel.caret.feature.host.duplicateHost
import xyz.frentzel.caret.feature.keys.KeysScreen
import xyz.frentzel.caret.feature.nav.isNavAtRoot
import xyz.frentzel.caret.feature.nav.popNav
import xyz.frentzel.caret.feature.nav.pushNav
import xyz.frentzel.caret.core.crypto.unlockFailureMessage
import xyz.frentzel.caret.feature.session.SessionsScreen
import xyz.frentzel.caret.feature.settings.SettingsScreen
import xyz.frentzel.caret.service.SessionAlerts
import xyz.frentzel.caret.ssh.AgentKey
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KNOWN_HOSTS_FILE_NAME
import xyz.frentzel.caret.ssh.KeyEnrolment
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.fido.YubiKeyDiscovery
import xyz.frentzel.caret.ssh.resolveAgentKeys
import xyz.frentzel.caret.ssh.resolveConnectionSpec
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.CaretTheme
import xyz.frentzel.caret.ui.design.readableInset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.runtime.mutableLongStateOf

/**
 * What is showing: [Hosts] (Home) at the root of the nav stack (`feature/nav/NavStack.kt`), every
 * other screen pushed on it.
 */
private sealed class Screen {
    data object Hosts : Screen()

    data class AddEditHost(val hostId: Long?) : Screen()

    /**
     * Pushed onto whichever screen opened the session, so back returns there with no rule of its own.
     *
     * Carries no session id: `targetSessionId` and SessionsScreen's own selection decide which session
     * shows, so the terminal can switch sessions without navigating.
     */
    data object Terminal : Screen()

    data object Keys : Screen()

    data object Settings : Screen()

}

class MainActivity : ComponentActivity() {

    companion object {
        /** Set on the notification's PendingIntent by buildNotification - see [handleIntent]. */
        const val EXTRA_OPEN_SESSIONS = "xyz.frentzel.caret.extra.OPEN_SESSIONS"
        private const val TAG = "MainActivity"
    }

    private val hostDao: HostDao get() = appContainer.hostDao
    private val groupDao: GroupDao get() = appContainer.groupDao
    private val credentialDao: CredentialDao get() = appContainer.credentialDao
    private val credentialVault: CredentialVault get() = appContainer.credentialVault
    private val hostVerificationGate: HostVerificationGate get() = appContainer.hostVerificationGate
    private val keyboardInteractiveGate: KeyboardInteractiveGate get() = appContainer.keyboardInteractiveGate
    private val sessionManager: SessionManager get() = appContainer.sessionManager
    private val keyEnrolment: KeyEnrolment get() = appContainer.keyEnrolment
    private val sessionAlerts: SessionAlerts get() = appContainer.sessionAlerts
    private val signatureGate: SignatureGate get() = appContainer.signatureGate
    private val securityKeyGate: SecurityKeyGate get() = appContainer.securityKeyGate
    private val biometricGate: BiometricGate get() = appContainer.biometricGate

    private val requestLocalNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private var notificationsGranted = mutableStateOf(true)
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsGranted.value = granted
        }

    // Consumed by a LaunchedEffect in setContent, the only scope screenKind lives in.
    private val openSessionsRequested = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntent(intent)

        lifecycleScope.launch {
            // USB and NFC discovery run only while an operation waits for a key; see YubiKeyDiscovery.
            repeatOnLifecycle(Lifecycle.State.STARTED) { securityKeyGate.serve(YubiKeyDiscovery(this@MainActivity)) }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                signatureGate.serve { p ->
                    // Cancellation propagates: SignatureGate reads a dismissed screen as CANCELLED,
                    // not as the user declining. Every other failure is a refusal, logged with its
                    // code so a spurious one can be told from a real "Cancel".
                    try {
                        biometricGate.authenticate(
                            this@MainActivity,
                            p.title,
                            p.subtitle,
                            description = p.description,
                            negativeLabel = p.negativeLabel,
                        )
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: BiometricAuthException) {
                        Log.w(TAG, "signature prompt refused: error ${e.errorCode} (${e.message})")
                        false
                    } catch (e: Exception) {
                        Log.w(TAG, "signature prompt failed", e)
                        false
                    }
                }
            }
        }

        // API 36+ Local Network Protection: without this runtime grant, connects to
        // RFC1918/link-local addresses - every host this app talks to - silently time out instead
        // of failing fast. Every host here is user-chosen, so it's safe to request unconditionally.
        // The permission exists from API 37; below that there is nothing to ask for.
        if (Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_LOCAL_NETWORK
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestLocalNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }

        // Sessions work either way; a denial only means less-visible background ones, surfaced by
        // the quiet banner below.
        notificationsGranted.value =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
        // Fresh launches only: dismissing the prompt is not a denial, so asking on every recreation
        // brought it back after each theme change or fold.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !notificationsGranted.value && savedInstanceState == null
        ) {
            requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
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
                // One stack of pushed screen names; empty is Home. See feature/nav/NavStack.kt.
                var navStack by rememberSaveable { mutableStateOf(emptyList<String>()) }

                fun push(kind: String) {
                    navStack = pushNav(navStack, kind)
                }

                // False at Home, where the BackHandler below is disabled so the system finishes the
                // Activity: back from Home has to exit the app rather than trap the user.
                fun popBack(): Boolean {
                    navStack = popNav(navStack) ?: return false
                    return true
                }

                fun goHome() {
                    navStack = emptyList()
                }

                // pushNav is idempotent on the top of the stack, so a second open while the
                // terminal is showing doesn't stack a second entry for back to press through.
                fun openTerminal() = push("terminal")

                // Nested screens pop this same state through their own back affordance, so system back is
                // wired in once here instead of per screen.
                BackHandler(enabled = !isNavAtRoot(navStack)) { popBack() }

                var editingHostId by rememberSaveable { mutableLongStateOf(-1L) }
                // One app-wide error dialog: connect, unlock and delete failures.
                var errorReport by remember { mutableStateOf<Pair<String, String>?>(null) }
                fun reportError(message: String, title: String) {
                    errorReport = title to message
                }
                // Set when a specific session is tapped, rather than always landing on the first
                // one.
                var targetSessionId by rememberSaveable { mutableStateOf<Long?>(null) }
                val scope = rememberCoroutineScope()

                val summaries by sessionManager.summaries.collectAsState()
                // The terminal hides nav chrome, so left up with nothing to show it strands the user
                // on an empty state with no tabs (issue #4). The tab underneath has its own.
                val terminalOnTop = navStack.lastOrNull() == "terminal"
                LaunchedEffect(terminalOnTop, summaries.isEmpty()) {
                    if (terminalOnTop && summaries.isEmpty()) popBack()
                }
                val screen =
                    when (navStack.lastOrNull()) {
                        "addEdit" -> Screen.AddEditHost(editingHostId.takeIf { it >= 0 })
                        "terminal" -> Screen.Terminal
                        "keys" -> Screen.Keys
                        "settings" -> Screen.Settings
                        else -> Screen.Hosts
                    }

                // Recording the id matters: leaving `targetSessionId` on whatever was last tapped
                // means connecting to a second host opens the first, with the second running unseen
                // behind it.
                fun openSession(spec: ConnectionSpec, agentKeys: List<AgentKey> = emptyList()): Long {
                    val id = sessionManager.openSession(spec, agentKeys)
                    targetSessionId = id
                    openTerminal()
                    return id
                }

                /**
                 * Connect to a host exactly as saved - vault credential and proxy-jump settings,
                 * and its id on the session.
                 *
                 * Hoisted out of `HomeScreen`'s `onConnectSaved` so the quick-connect offer runs the same path. A
                 * near-copy would drift - quietly losing proxy hops, say - and a host that connects from one button
                 * and fails from the other is the result.
                 *
                 * Skips the agent consent prompt: only [connectSaved] and the dialog's answers may call it.
                 */
                fun connectSavedResolved(
                    host: HostEntity,
                    approvedKeys: List<CredentialEntity> = emptyList(),
                    notice: String? = null,
                ) {
                    scope.launch {
                        try {
                            val spec = resolveConnectionSpec(
                                host,
                                hostDao,
                                credentialVault,
                                this@MainActivity
                            )
                            // A key that cannot be unsealed costs the forwarding, never the connection.
                            val agentKeys = try {
                                appContainer.sshBackend.keyFormats.resolveAgentKeys(approvedKeys, credentialVault, this@MainActivity)
                            } catch (e: CancellationException) {
                                // The screen went away mid-prompt: abandon the connect instead of
                                // opening it without the keys the user approved.
                                throw e
                            } catch (e: Exception) {
                                if (!e.isBiometricCancellation()) reportError(
                                    "Couldn't unlock a Key to forward, so this connection has no Agent Forwarding: " +
                                            (e.message ?: "unknown error"),
                                    title = "Agent Forwarding is off",
                                )
                                emptyList()
                            }
                            val id = openSession(spec, agentKeys)
                            notice?.let { sessionAlerts.notice(id, spec.hostname, it) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // A cancelled biometric prompt is the user changing their mind; only a
                            // genuine failure (lockout, no credential) gets surfaced.
                            if (!e.isBiometricCancellation()) reportError(
                                unlockFailureMessage(e),
                                title = "Couldn't unlock Credential",
                            )
                        }
                    }
                }

                // A selected key that no longer exists is not offered, so a deleted key can never be
                // forwarded.
                fun connectSaved(host: HostEntity) {
                    scope.launch {
                        val offered = offeredAgentKeys(host, host.agentKeyIds, credentialDao::getById)
                        if (offered.isEmpty()) {
                            // Forwarding is on but nothing can be offered: connect, but say so, or the
                            // switch reads as working.
                            val name = host.label?.takeIf { it.isNotBlank() } ?: host.hostname
                            connectSavedResolved(
                                host,
                                notice = "No Keys to forward for $name. Pick one in the server's settings."
                                    .takeIf { host.agentForwarding },
                            )
                        } else {
                            // No prompt: turning Agent Forwarding on and picking the keys in the
                            // server's settings is the consent. The session shows AGENT while
                            // they are offered, and each Signature still asks where the key wants it.
                            connectSavedResolved(host, offered)
                        }
                    }
                }

                val openSessionsRequestedState by openSessionsRequested
                LaunchedEffect(openSessionsRequestedState) {
                    if (openSessionsRequestedState) {
                        openTerminal()
                        openSessionsRequested.value = false
                    }
                }



                val screenContent: @Composable (PaddingValues) -> Unit = { innerPadding ->
                    BoxWithConstraints(modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)) {
                        val fullWidth =
                            screen is Screen.Terminal
                        CompositionLocalProvider(
                            LocalReadableInset provides if (fullWidth) 0.dp else readableInset(maxWidth),
                        ) {
                            Column(
                                // Consumed on the terminal too: the Key Row's imePadding then adds
                                // only what the keyboard covers beyond the navigation bar this Box
                                // already padded for. Unconsumed, it counted that bar twice and left
                                // a strip of its height between the Key Row and the keyboard.
                                modifier =
                                    // The terminal also clears the display cutout, which the
                                    // Scaffold's system-bar insets leave out: sideways, the camera
                                    // would cover the first columns. Only what the bars didn't pad.
                                    if (fullWidth) Modifier.fillMaxSize().consumeWindowInsets(innerPadding)
                                        .windowInsetsPadding(WindowInsets.displayCutout)
                                    else Modifier
                                        .fillMaxSize()
                                        .consumeWindowInsets(innerPadding)
                                        .imePadding()
                            ) {
                                val notificationsBannerVisible by notificationsGranted
                                // Never over the terminal, whose chrome is fixed at two strips - this
                                // made a third, pushing the grid down. It loses nothing by being
                                // absent: it is about sessions running in the background, which is not
                                // what you are looking at.
                                if (!notificationsBannerVisible && summaries.isNotEmpty() && screen !is Screen.Terminal) {
                                    NotificationsDeniedBanner()
                                }
                                // Every screen but the terminal slides in on a push and back out on a
                                // pop. The terminal is never animated: an animation composes the old
                                // and new screens together for a moment, and two live views of one
                                // session must not overlap.
                                val renderScreen: @Composable ColumnScope.(Screen) -> Unit = { current ->
                                when (current) {
                                    is Screen.Hosts -> {
                                        val hosts by hostDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        val recents by hostDao.observeRecents()
                                            .collectAsState(initial = emptyList())
                                        val groups by groupDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        HomeScreen(
                                            hosts = hosts,
                                            recents = recents,
                                            groups = groups,
                                            onUpdateGroup = { scope.launch { groupDao.update(it) } },
                                            onDeleteGroup = { g ->
                                                // The foreign key ungroups its hosts.
                                                scope.launch { groupDao.delete(g) }
                                            },
                                            onMoveToGroup = { host, groupId ->
                                                scope.launch { hostDao.update(host.copy(groupId = groupId)) }
                                            },
                                            liveSessions = summaries,
                                            onOpenSession = { id ->
                                                targetSessionId = id
                                                openTerminal()
                                            },
                                            onReconnectSession = sessionManager::reconnectNow,
                                            onCloseSession = sessionManager::closeSession,
                                            onOpenKeys = { push("keys") },
                                            onOpenSettings = { push("settings") },
                                            onConnectSaved = { host -> connectSaved(host) },
                                            onAddHost = {
                                                editingHostId = -1L
                                                push("addEdit")
                                            },
                                            onEditHost = {
                                                editingHostId = it.id
                                                push("addEdit")
                                            },
                                            onDeleteHost = { host ->
                                                scope.launch {
                                                    deleteHostWithCleanup(host, hostDao, credentialDao)
                                                        ?.let { reportError(it, title = "Couldn't delete server") }
                                                }
                                            },
                                            onDuplicateHost = { host ->
                                                scope.launch {
                                                    duplicateHost(host, hostDao)
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.AddEditHost -> {
                                        val hosts by hostDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        AddEditHostScreen(
                                            existing = hosts.firstOrNull { it.id == current.hostId },
                                            hostDao = hostDao,
                                            groupDao = groupDao,
                                            credentialVault = credentialVault,
                                            keyFormats = appContainer.sshBackend.keyFormats,
                                            credentialDao = credentialDao,
                                            keyEnrolment = keyEnrolment,
                                            onDone = { popBack() },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.Terminal -> {
                                        val hosts by hostDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        val groups by groupDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        SessionsScreen(
                                            sessionManager = sessionManager,
                                            hosts = hosts,
                                            groups = groups,
                                            onNewSession = { goHome() },
                                            initialSessionId = targetSessionId,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.Settings -> {
                                        SettingsScreen(
                                            onBack = { popBack() },
                                            knownHostsFile = File(filesDir, KNOWN_HOSTS_FILE_NAME),
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.Keys -> {
                                        KeysScreen(
                                            onBack = { popBack() },
                                            credentialDao = credentialDao,
                                            credentialVault = credentialVault,
                                            keyFormats = appContainer.sshBackend.keyFormats,
                                            hostDao = hostDao,
                                            biometricGate = biometricGate,
                                            securityKeyGate = securityKeyGate,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                }
                                }
                                if (screen is Screen.Terminal) {
                                    renderScreen(screen)
                                } else {
                                    AnimatedContent(
                                        targetState = screen to navStack.size,
                                        contentKey = { it.first },
                                        transitionSpec = { screenTransition(pushing = targetState.second >= initialState.second) },
                                        label = "screen",
                                        modifier = Modifier.weight(1f),
                                    ) { (current, _) ->
                                        Column(Modifier.fillMaxSize()) { renderScreen(current) }
                                    }
                                }
                            }
                        }

                        val pendingHostVerification by hostVerificationGate.pending.collectAsState()
                        pendingHostVerification.values.firstOrNull()
                            ?.let { HostVerificationDialog(it) }

                        val pendingKeyboardInteractive by keyboardInteractiveGate.pending.collectAsState()
                        pendingKeyboardInteractive.values.firstOrNull()
                            ?.let { KeyboardInteractiveDialog(it) }

                        val securityKeyPrompt by securityKeyGate.prompt.collectAsState()
                        securityKeyPrompt?.let { prompt ->
                            SecurityKeyDialog(
                                prompt = prompt,
                                onPin = securityKeyGate::submitPin,
                                onCancel = securityKeyGate::cancelPrompt,
                            )
                        }


                        errorReport?.let { (title, message) ->
                            AlertDialog(
                                onDismissRequest = { errorReport = null },
                                title = { Text(title) },
                                text = { Text(message) },
                                confirmButton = { TextButton(onClick = { errorReport = null }) { Text("OK") } },
                            )
                        }

                    }
                }

                // No bars of its own: innerPadding is the system bars' insets.
                Scaffold { innerPadding -> screenContent(innerPadding) }
            }
        }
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
            openSessionsRequested.value = true
        }
    }
}

/** A slim card - it never blocks anything, so a dialog would overstate it. */
@Composable
private fun NotificationsDeniedBanner(modifier: Modifier = Modifier) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalReadableInset.current)
            .padding(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Text(
            "Notifications are off - running sessions won't show a status. Enable them in system settings.",
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * A push slides the new screen in a little from the end edge over a fade; a pop does the reverse.
 * Short and small, so it reads as depth, not as a page flip.
 */
private fun screenTransition(pushing: Boolean): ContentTransform {
    val distance = { width: Int -> width / 8 }
    val enter = fadeIn(tween(220)) + slideInHorizontally(tween(260)) { if (pushing) distance(it) else -distance(it) }
    val exit = fadeOut(tween(160)) + slideOutHorizontally(tween(260)) { if (pushing) -distance(it) else distance(it) }
    return enter togetherWith exit
}
