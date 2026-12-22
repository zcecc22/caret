package xyz.frentzel.caret

import androidx.compose.ui.res.painterResource
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import xyz.frentzel.caret.core.ui.AgentConsentRequest
import xyz.frentzel.caret.core.ui.agentConsentRequestSaver
import xyz.frentzel.caret.core.ui.AgentForwardingDialog
import xyz.frentzel.caret.core.ui.offeredAgentKeys
import xyz.frentzel.caret.core.ui.HostVerificationDialog
import xyz.frentzel.caret.core.ui.KeyboardInteractiveDialog
import xyz.frentzel.caret.core.ui.SecurityKeyDialog
import xyz.frentzel.caret.core.ui.QuickConnectPasswordDialog
import xyz.frentzel.caret.core.ui.QuickConnectSavedHostDialog
import xyz.frentzel.caret.feature.home.HomeScreen
import xyz.frentzel.caret.feature.home.QuickConnectTarget
import xyz.frentzel.caret.feature.home.savedHostsMatching
import xyz.frentzel.caret.feature.host.AddEditHostScreen
import xyz.frentzel.caret.feature.host.deleteHostWithCleanup
import xyz.frentzel.caret.feature.host.duplicateHost
import xyz.frentzel.caret.feature.keys.KeysScreen
import xyz.frentzel.caret.feature.nav.AppDestination
import xyz.frentzel.caret.feature.nav.isNavAtRoot
import xyz.frentzel.caret.feature.nav.popNav
import xyz.frentzel.caret.core.crypto.unlockFailureMessage
import xyz.frentzel.caret.feature.session.SessionsListScreen
import xyz.frentzel.caret.feature.session.SessionsScreen
import xyz.frentzel.caret.feature.settings.KnownHostsScreen
import xyz.frentzel.caret.feature.settings.LicenseScreen
import xyz.frentzel.caret.feature.settings.SettingsScreen
import xyz.frentzel.caret.feature.settings.TerminalSettingsScreen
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
 * Screens pushed on top of whichever [AppDestination] tab is selected, except
 * [Hosts]/[Sessions]/[Keys]/[Settings], which are also a tab's own root content. They stay
 * [Screen] cases and don't fold into [AppDestination] because rendering needs per-instance data an
 * enum cannot carry.
 */
private sealed class Screen {
    data object Hosts : Screen()

    data class AddEditHost(val hostId: Long?) : Screen()

    /** The overview list. The terminal itself is [Terminal]. */
    data object Sessions : Screen()

    /**
     * Pushed above the nav bar onto whichever destination opened the session, which makes "back returns
     * to where the session was opened from" fall out of [popNav] with no rule of its own.
     *
     * Carries no session id: `targetSessionId` and SessionsScreen's own selection decide which session
     * shows, so the terminal can switch sessions without navigating.
     */
    data object Terminal : Screen()

    data object Keys : Screen()

    data object Settings : Screen()

    data object TerminalSettings : Screen()


    data object KnownHosts : Screen()

    data object License : Screen()
}

/**
 * A quick-connect target that matched something already saved, waiting on the user to choose.
 *
 * The target is kept beside the matches because "Enter password" has to fall through to the
 * connection the user typed, and reparsing the box would reread text they may have edited since.
 */
private data class SavedHostOffer(
    val target: QuickConnectTarget,
    val matches: List<HostEntity>,
)

private data class PendingAgentConsent(val host: HostEntity, val keys: List<CredentialEntity>)

/**
 * A quick-connect password the user asked to keep, held until its session authenticates or fails.
 *
 * A type instead of three loose `var`s so a save cannot be attributed to the wrong session id and
 * write one host's password against another host's row. [password] lives here in memory and nowhere
 * else until storePassword takes it; never in saved instance state.
 */
private data class PendingCredentialSave(
    val sessionId: Long,
    val target: QuickConnectTarget,
    val password: String,
)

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
                // A pair instead of one flat back stack, so a tab switch and a push-within-a-tab
                // stay distinguishable; see [popNav] and [isNavAtRoot].
                var destination by rememberSaveable { mutableStateOf(AppDestination.HOSTS) }
                var subStack by rememberSaveable { mutableStateOf(emptyList<String>()) }

                fun push(kind: String) {
                    subStack = subStack + kind
                }

                // False at the true root, where the BackHandler below is disabled so the system
                // finishes the Activity. Back from Home has to exit the app rather than trap the
                // user.
                fun popBack(): Boolean {
                    val popped = popNav(destination, subStack) ?: return false
                    destination = popped.first
                    subStack = popped.second
                    return true
                }

                // A tab switch is never a push, so any screen mid-flow inside the previous tab is
                // dropped.
                fun selectDestination(dest: AppDestination) {
                    destination = dest
                    subStack = emptyList()
                }

                // Idempotent on the top of the stack: a second open while the terminal is already
                // showing - tapping another session in the wide-window list pane, say - must not
                // stack a second entry that back would then have to be pressed through
                // twice.
                fun openTerminal() {
                    if (subStack.lastOrNull() != "terminal") push("terminal")
                }

                // Nested screens pop this same state through their own back affordance, so system back is
                // wired in once here instead of per screen.
                BackHandler(enabled = !isNavAtRoot(destination, subStack)) { popBack() }

                var editingHostId by rememberSaveable { mutableLongStateOf(-1L) }
                // One app-wide error dialog: connect, unlock and delete failures.
                var errorReport by remember { mutableStateOf<Pair<String, String>?>(null) }
                fun reportError(message: String, title: String) {
                    errorReport = title to message
                }
                var pendingQuickConnect by remember { mutableStateOf<QuickConnectTarget?>(null) }
                // Plain `remember`: a question that outlived the process that asked it would be
                // answered blind.
                var pendingSavedHostOffer by remember { mutableStateOf<SavedHostOffer?>(null) }
                // Plain `remember`, never `rememberSaveable`: it holds a password for as long as
                // the attempt it belongs to, and saved instance state would put a plaintext
                // credential somewhere the vault does not control.
                var pendingCredentialSave by remember { mutableStateOf<PendingCredentialSave?>(null) }
                // Only ids are saved, so the Activity being recreated (fold, rotation) does not eat
                // the prompt. The host and keys are re-read from the database on restore and the
                // user answers the dialog again; the saver drops it after process death.
                var agentConsentRequest by rememberSaveable(stateSaver = agentConsentRequestSaver()) {
                    mutableStateOf<AgentConsentRequest?>(null)
                }
                var pendingAgentConsent by remember { mutableStateOf<PendingAgentConsent?>(null) }
                // Set when a specific session is tapped, rather than always landing on the first
                // one.
                var targetSessionId by rememberSaveable { mutableStateOf<Long?>(null) }
                val scope = rememberCoroutineScope()

                val summaries by sessionManager.summaries.collectAsState()
                // The terminal hides nav chrome, so left up with nothing to show it strands the user
                // on an empty state with no tabs (issue #4). The tab underneath has its own.
                val terminalOnTop = subStack.lastOrNull() == "terminal"
                LaunchedEffect(terminalOnTop, summaries.isEmpty()) {
                    if (terminalOnTop && summaries.isEmpty()) popBack()
                }
                val screen =
                    when (subStack.lastOrNull()) {
                        "addEdit" -> Screen.AddEditHost(editingHostId.takeIf { it >= 0 })
                        "knownHosts" -> Screen.KnownHosts
                        "terminalSettings" -> Screen.TerminalSettings
                        "license" -> Screen.License
                        "terminal" -> Screen.Terminal
                        else ->
                            when (destination) {
                                AppDestination.HOSTS -> Screen.Hosts
                                AppDestination.SESSIONS -> Screen.Sessions
                                AppDestination.KEYS -> Screen.Keys
                                AppDestination.SETTINGS -> Screen.Settings
                            }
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
                 * Connect to a host exactly as saved - vault credential, resilient-session and proxy-jump settings,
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
                                    "Couldn't unlock a key to forward, so this connection has no agent forwarding: " +
                                            (e.message ?: "unknown error"),
                                    title = "Agent forwarding is off",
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
                                title = "Couldn't unlock credential",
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
                                notice = "No keys to forward for $name. Pick one in host settings."
                                    .takeIf { host.agentForwarding },
                            )
                        } else {
                            agentConsentRequest = AgentConsentRequest(host.id, offered.map { it.id })
                            pendingAgentConsent = PendingAgentConsent(host, offered)
                        }
                    }
                }

                fun clearAgentConsent() {
                    agentConsentRequest = null
                    pendingAgentConsent = null
                }

                LaunchedEffect(Unit) {
                    val request = agentConsentRequest
                    if (request == null || pendingAgentConsent != null) return@LaunchedEffect
                    val host = hostDao.getById(request.hostId)
                    val offered = offeredAgentKeys(host, request.keyIds, credentialDao::getById)
                    // A tap on another host while this was reading owns the prompt now.
                    if (agentConsentRequest != request || pendingAgentConsent != null) return@LaunchedEffect
                    if (host == null || offered.isEmpty()) {
                        agentConsentRequest = null
                    } else {
                        pendingAgentConsent = PendingAgentConsent(host, offered)
                    }
                }

                val openSessionsRequestedState by openSessionsRequested
                LaunchedEffect(openSessionsRequestedState) {
                    if (openSessionsRequestedState) {
                        openTerminal()
                        openSessionsRequested.value = false
                    }
                }

                // The other half of the opt-in save: wait for the session the user ticked the box for to
                // settle, and write the host and credential only if it reached CONNECTED.
                //
                // Waits on `sessionManager.summaries` rather than the `summaries` collected above.
                // Keying on the collected list ran the effect against whatever snapshot composition
                // held when the save was recorded - for the composition that sets it, the list from
                // before `openSession` registered anything - so the session looked absent, the effect
                // concluded it had gone, and the save was dropped. Ticked box, successful connect,
                // nothing saved.
                //
                // `seen` separates "hasn't appeared yet" from "appeared and then vanished". Without
                // it the first looks like the second and the save is dropped again.
                val saveRequest = pendingCredentialSave
                LaunchedEffect(saveRequest) {
                    if (saveRequest == null) return@LaunchedEffect
                    var seen = false
                    val settled =
                        sessionManager.summaries.first { list ->
                            val summary = list.firstOrNull { it.id == saveRequest.sessionId }
                            if (summary != null) seen = true
                            when (summary?.status) {
                                SessionStatus.CONNECTED, SessionStatus.FAILED, SessionStatus.DISCONNECTED -> true
                                SessionStatus.CONNECTING, SessionStatus.RECONNECTING -> false
                                // Absent: not registered yet, or closed after we saw it.
                                null -> seen
                            }
                        }

                    // Clearing `pendingCredentialSave` last is load-bearing. It is this effect's
                    // own key, so writing to it recomposes and cancels the coroutine currently
                    // running; clearing before the vault write cancelled `storePassword` mid-flight
                    // and nothing was persisted. Traced on device: the effect reached CONNECTED and
                    // then stopped. Every exit path below falls through to the single clear at the
                    // end.
                    val connected =
                        settled.firstOrNull { it.id == saveRequest.sessionId }?.status == SessionStatus.CONNECTED
                    if (connected) {
                        // `requireBiometric = false`: a host being created right now is not
                        // configured for biometric gating, and defaulting it on would impose a
                        // prompt nobody asked for.
                        val target = saveRequest.target
                        // A Keystore or database failure here must not escape: an uncaught throw in
                        // this effect crashed the app, with the session already connected.
                        try {
                            val credentialId =
                                credentialVault.storePassword(
                                    password = saveRequest.password,
                                    label = "${target.username}@${target.host}",
                                    requireBiometric = false,
                                    activity = this@MainActivity,
                                )
                            hostDao.insert(
                                HostEntity(
                                    label = null,
                                    hostname = target.host,
                                    port = target.port,
                                    username = target.username,
                                    credentialId = credentialId,
                                    lastConnectedAt = System.currentTimeMillis(),
                                    createdAt = System.currentTimeMillis(),
                                ),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "saving the quick-connect host failed", e)
                            reportError(
                                "Connected, but the host and password could not be saved: ${e.message ?: "unknown error"}",
                                title = "Couldn't save host",
                            )
                        }
                    }
                    pendingCredentialSave = null
                }

                // The chrome decorates a destination's own root only; anything pushed on top reads
                // as a focused flow. That is also what hoists the terminal above the nav bar: with
                // no bottomBar, Scaffold's contentWindowInsets shrink to the status bar and it gets
                // the whole window.
                val navChromeVisible = subStack.isEmpty()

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
                                modifier =
                                    if (fullWidth) Modifier.fillMaxSize()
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
                                when (val current = screen) {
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
                                            onSetHostPositions = { hostDao.setPositions(it) },
                                            onSetGroupPositions = { groupDao.setPositions(it) },
                                            onMoveToGroup = { host, groupId ->
                                                scope.launch { hostDao.update(host.copy(groupId = groupId, position = null)) }
                                            },
                                            liveSessions = summaries,
                                            onQuickConnect = { target: QuickConnectTarget ->
                                                // Offer the saved credential instead of asking for a
                                                // password the vault already holds. `hosts` is the same
                                                // observeAll() the cards are drawn from, so the offer
                                                // can never rest on a staler list than the screen.
                                                val matches = savedHostsMatching(target, hosts)
                                                if (matches.isEmpty()) {
                                                    pendingQuickConnect = target
                                                } else {
                                                    pendingSavedHostOffer =
                                                        SavedHostOffer(target, matches)
                                                }
                                            },
                                            onOpenSession = { id ->
                                                targetSessionId = id
                                                openTerminal()
                                            },
                                            onOpenSessionList = { selectDestination(AppDestination.SESSIONS) },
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
                                                        ?.let { reportError(it, title = "Couldn't delete host") }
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

                                    is Screen.Sessions -> {
                                        // Only for resolving each session's display name:
                                        // SessionSummary carries a hostId; the row itself never travels
                                        // with it.
                                        val hosts by hostDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        SessionsListScreen(
                                            summaries = summaries,
                                            hosts = hosts,
                                            onOpenSession = { id ->
                                                targetSessionId = id
                                                openTerminal()
                                            },
                                            onReconnect = sessionManager::reconnectNow,
                                            onClose = sessionManager::closeSession,
                                            onOpenHosts = { selectDestination(AppDestination.HOSTS) },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.Terminal -> {
                                        val hosts by hostDao.observeAll()
                                            .collectAsState(initial = emptyList())
                                        SessionsScreen(
                                            sessionManager = sessionManager,
                                            hosts = hosts,
                                            onNewSession = { selectDestination(AppDestination.HOSTS) },
                                            initialSessionId = targetSessionId,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.Settings -> {
                                        SettingsScreen(
                                            onOpenTerminalSettings = { push("terminalSettings") },
                                            onOpenKnownHosts = { push("knownHosts") },
                                            onOpenLicenses = { push("license") },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.TerminalSettings -> {
                                        TerminalSettingsScreen(
                                            onBack = { popBack() },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.Keys -> {
                                        KeysScreen(
                                            credentialDao = credentialDao,
                                            credentialVault = credentialVault,
                                            keyFormats = appContainer.sshBackend.keyFormats,
                                            hostDao = hostDao,
                                            biometricGate = biometricGate,
                                            securityKeyGate = securityKeyGate,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.KnownHosts -> {
                                        KnownHostsScreen(
                                            knownHostsFile = File(filesDir, KNOWN_HOSTS_FILE_NAME),
                                            onBack = { popBack() },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }

                                    is Screen.License -> {
                                        LicenseScreen(
                                            onBack = { popBack() },
                                            modifier = Modifier.weight(1f),
                                        )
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

                        // Never shown alongside the password prompt: "Enter password" hands the
                        // same target to it.
                        pendingSavedHostOffer?.let { offer ->
                            QuickConnectSavedHostDialog(
                                target = offer.target,
                                matches = offer.matches,
                                onUseSaved = { host ->
                                    pendingSavedHostOffer = null
                                    connectSaved(host)
                                },
                                onEnterPassword = {
                                    pendingSavedHostOffer = null
                                    pendingQuickConnect = offer.target
                                },
                                onCancel = { pendingSavedHostOffer = null },
                            )
                        }

                        pendingAgentConsent?.let { consent ->
                            AgentForwardingDialog(
                                hostName = consent.host.label?.takeIf { it.isNotBlank() } ?: consent.host.hostname,
                                keys = consent.keys,
                                onForward = { approved ->
                                    clearAgentConsent()
                                    connectSavedResolved(consent.host, approved)
                                },
                                onWithoutForwarding = {
                                    clearAgentConsent()
                                    connectSavedResolved(consent.host)
                                },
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

                        pendingQuickConnect?.let { target ->
                            QuickConnectPasswordDialog(
                                target = target,
                                onCancel = { pendingQuickConnect = null },
                                onConnect = { password, save ->
                                    pendingQuickConnect = null
                                    val sessionId =
                                        sessionManager.openSession(
                                            ConnectionSpec(
                                                target.host,
                                                target.port,
                                                target.username,
                                                AuthMethod.Password(password),
                                                hostId = null
                                            ),
                                        )
                                    // Recorded here, acted on by the LaunchedEffect below once the
                                    // session is actually CONNECTED. Saving on the tap would
                                    // happily persist a typo.
                                    if (save) pendingCredentialSave =
                                        PendingCredentialSave(sessionId, target, password)
                                    // Quick connect goes through sessionManager directly, having a
                                    // password to hand off, so it needs its own copy of
                                    // openSession's landing behaviour.
                                    targetSessionId = sessionId
                                    openTerminal()
                                },
                            )
                        }
                    }
                }

                // Scaffold's own bottomBar slot, so its insets fold into innerPadding.
                Scaffold(
                    bottomBar = {
                        if (navChromeVisible) CaretNavigationBar(
                            selected = destination,
                            onSelect = ::selectDestination
                        )
                    },
                ) { innerPadding -> screenContent(innerPadding) }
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

/**
 * One item per [AppDestination], in enum declaration order.
 *
 * [alwaysShowLabel] stays `true`, so the visible label is also the accessible name and
 * `contentDescription = null` on the [Icon] is correct: a description would make TalkBack read
 * every tab twice.
 */
@Composable
private fun CaretNavigationBar(
    selected: AppDestination,
    onSelect: (AppDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    NavigationBar(modifier = modifier) {
        AppDestination.entries.forEach { destination ->
            NavigationBarItem(
                selected = destination == selected,
                onClick = { onSelect(destination) },
                icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                label = { Text(destination.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = MaterialTheme.colorScheme.tertiary,
                    selectedTextColor = MaterialTheme.colorScheme.tertiary,
                    indicatorColor = MaterialTheme.colorScheme.tertiaryContainer,
                ),
            )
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
