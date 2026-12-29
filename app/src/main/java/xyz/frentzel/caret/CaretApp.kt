package xyz.frentzel.caret

import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.ui.HostVerificationDialog
import xyz.frentzel.caret.core.ui.KeyboardInteractiveDialog
import xyz.frentzel.caret.core.ui.SecurityKeyDialog
import xyz.frentzel.caret.core.ui.StopForwardingDialog
import xyz.frentzel.caret.feature.home.HomeScreen
import xyz.frentzel.caret.feature.host.AddEditHostScreen
import xyz.frentzel.caret.feature.host.HostEditors
import xyz.frentzel.caret.feature.host.deleteHostWithCleanup
import xyz.frentzel.caret.feature.host.duplicateHost
import xyz.frentzel.caret.feature.keys.InstallKeysScreen
import xyz.frentzel.caret.feature.keys.KeyInstalls
import xyz.frentzel.caret.feature.keys.KeysScreen
import xyz.frentzel.caret.feature.keys.SessionSignaturesScreen
import xyz.frentzel.caret.feature.keys.SignatureHistoryScreen
import xyz.frentzel.caret.feature.keys.checkOn
import xyz.frentzel.caret.feature.keys.installOn
import xyz.frentzel.caret.feature.nav.Screen
import xyz.frentzel.caret.feature.nav.isNavAtRoot
import xyz.frentzel.caret.feature.nav.popNav
import xyz.frentzel.caret.feature.nav.pushNav
import xyz.frentzel.caret.feature.session.SessionsScreen
import xyz.frentzel.caret.feature.settings.SettingsScreen
import xyz.frentzel.caret.ssh.KNOWN_HOSTS_FILE_NAME
import xyz.frentzel.caret.ssh.SignatureHistory
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.readableInset

/** The whole UI: navigation, the screens, and the dialogs that can appear over any of them. */
@Composable
internal fun CaretApp(
    container: AppContainer,
    openSessionsRequested: OpenSessions?,
    onSessionsOpened: () -> Unit,
    notificationsAllowed: Boolean,
) {
    // Empty is Home.
    var navStack by rememberSaveable { mutableStateOf(emptyList<Screen>()) }
    val screen = navStack.lastOrNull() ?: Screen.Home
    fun push(next: Screen) { navStack = pushNav(navStack, next) }
    fun pop() { popNav(navStack)?.let { navStack = it } }

    // Off at Home, so the system finishes the Activity there: back has to exit the app rather than
    // trap the user. Nested screens pop this same stack through their own back button.
    BackHandler(enabled = !isNavAtRoot(navStack)) { pop() }

    // Which session the terminal opens on. Recorded on every open: left on whatever was last tapped,
    // connecting to a second server showed the first, with the second running unseen behind it.
    var targetSessionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var timesOpened by rememberSaveable { mutableIntStateOf(0) }
    fun openTerminal(sessionId: Long) {
        targetSessionId = sessionId
        timesOpened++
        push(Screen.Terminal)
    }
    LaunchedEffect(openSessionsRequested) {
        if (openSessionsRequested != null) {
            openSessionsRequested.sessionId?.let(::openTerminal) ?: push(Screen.Terminal)
            onSessionsOpened()
        }
    }

    // The terminal has no bar of its own, so with no session left it would strand the user.
    val summaries by container.sessionManager.summaries.collectAsState()
    LaunchedEffect(screen, summaries.isEmpty()) {
        if (screen == Screen.Terminal && summaries.isEmpty()) pop()
    }

    // The editor's form holds secrets, and leaving can skip its own Save and Discard (the
    // terminal's Servers row goes straight Home).
    val activity = LocalActivity.current as ComponentActivity
    val editing = navStack.any { it is Screen.EditServer }
    LaunchedEffect(editing) {
        if (!editing) ViewModelProvider(activity)[HostEditors::class.java].close()
    }

    // An installation outlives its screen and a rotation; it asks on whichever activity is there.
    val installs = remember(activity) { ViewModelProvider(activity)[KeyInstalls::class.java] }
    DisposableEffect(activity) {
        installs.activity = activity
        onDispose { if (installs.activity === activity) installs.activity = null }
    }
    val installing = navStack.any { it is Screen.InstallKeys }
    LaunchedEffect(installing) { if (!installing) installs.close() }

    // One app-wide error dialog: connect, unlock and delete failures. Title to message.
    var errorReport by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    val connector = remember(container, activity) {
        ServerConnector(container, activity, scope, onOpened = ::openTerminal, onError = { title, message -> errorReport = title to message })
    }

    // A deleted Key takes its history with it, however it was deleted.
    LaunchedEffect(container) {
        withContext(Dispatchers.IO) {
            container.signatureHistory.followKeys(
                container.credentialDao.observeAll().map { rows ->
                    rows.mapNotNull { it.publicKeyText?.let(SshPublicKey::fromLine)?.let(SignatureHistory::fingerprintOf) }.toSet()
                },
            )
        }
    }

    // Collected here, once: a query per screen started over on every visit, and each began empty.
    val hostsFlow = remember(container) { container.hostDao.observeAll() }
    val hosts by hostsFlow.collectAsState<List<HostEntity>, List<HostEntity>?>(initial = null)

    val content: @Composable (Screen, Modifier) -> Unit = { current, modifier ->
        when (current) {
            Screen.Home -> HomeScreen(
                hosts = hosts,
                liveSessions = summaries,
                onOpenSession = ::openTerminal,
                onReconnectSession = connector::reconnect,
                onCloseSession = container.sessionManager::closeSession,
                onOpenKeys = { push(Screen.Keys) },
                onOpenSettings = { push(Screen.Settings) },
                onConnectSaved = connector::connect,
                onAddHost = { push(Screen.EditServer(null)) },
                onEditHost = { push(Screen.EditServer(it.id)) },
                onDeleteHost = { host ->
                    scope.launch {
                        deleteHostWithCleanup(host, container.hostDao, container.credentialDao)
                            ?.let { errorReport = "Couldn't delete Server" to it }
                    }
                },
                onDuplicateHost = { host -> scope.launch { duplicateHost(host, container.hostDao) } },
                modifier = modifier,
            )

            is Screen.EditServer -> {
                val existing = hosts?.firstOrNull { it.id == current.hostId }
                // Not before the server is loaded: the form opens once, on what it is given.
                if (current.hostId == null || existing != null) AddEditHostScreen(
                    existing = existing,
                    hostDao = container.hostDao,
                    credentialVault = container.credentialVault,
                    keyFormats = container.sshBackend.keyFormats,
                    credentialDao = container.credentialDao,
                    onDone = ::pop,
                    modifier = modifier,
                )
            }

            Screen.Terminal -> SessionsScreen(
                sessionManager = container.sessionManager,
                hosts = hosts.orEmpty(),
                onServers = { navStack = emptyList() },
                onReconnect = connector::reconnect,
                initialSessionId = targetSessionId,
                timesOpened = timesOpened,
                onShown = { targetSessionId = it },
                onSignatures = { id, name -> push(Screen.SessionSignatures(id, name)) },
                modifier = modifier,
            )

            Screen.Settings -> SettingsScreen(
                onBack = ::pop,
                knownHostsFile = File(LocalContext.current.filesDir, KNOWN_HOSTS_FILE_NAME),
                modifier = modifier,
            )

            Screen.Keys -> KeysScreen(
                onBack = ::pop,
                credentialDao = container.credentialDao,
                credentialVault = container.credentialVault,
                keyFormats = container.sshBackend.keyFormats,
                hostDao = container.hostDao,
                biometricGate = container.biometricGate,
                securityKeyGate = container.securityKeyGate,
                onHistory = { fingerprint, label -> push(Screen.SignatureHistory(fingerprint, label)) },
                onInstall = { push(Screen.InstallKeys(it)) },
                modifier = modifier,
            )
            is Screen.InstallKeys -> InstallKeysScreen(
                installs = installs,
                keyId = current.keyId,
                hosts = hosts.orEmpty(),
                credentialDao = container.credentialDao,
                onCheck = { targets ->
                    installs.check(targets) { host, asking ->
                        checkOn(host, asking, container.hostDao, container.credentialVault, container.keyInstaller)
                    }
                },
                onInstall = { targets, edit, signInWith ->
                    installs.install(targets) { host, seen, asking ->
                        installOn(host, seen, edit, signInWith, asking, container.hostDao, container.credentialDao, container.credentialVault, container.keyInstaller)
                    }
                },
                onBack = ::pop,
                modifier = modifier,
            )
            is Screen.SessionSignatures -> SessionSignaturesScreen(
                history = container.signatureHistory,
                sessionId = current.sessionId,
                sessionName = current.name,
                credentialDao = container.credentialDao,
                onBack = ::pop,
                modifier = modifier,
            )
            is Screen.SignatureHistory -> SignatureHistoryScreen(
                history = container.signatureHistory,
                fingerprint = current.fingerprint,
                keyLabel = current.keyLabel,
                onBack = ::pop,
                modifier = modifier,
            )
        }
    }

    // No bars of its own: innerPadding is the system bars' insets.
    Scaffold { innerPadding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(innerPadding)) {
            val terminal = screen == Screen.Terminal
            CompositionLocalProvider(LocalReadableInset provides if (terminal) 0.dp else readableInset(maxWidth)) {
                Column(
                    // Consumed on the terminal too: the Key Row's imePadding then adds only what the
                    // keyboard covers beyond the navigation bar this Box already padded for.
                    // Unconsumed, it counted that bar twice and left a strip of its height between
                    // the Key Row and the keyboard.
                    modifier =
                        // The terminal also clears the display cutout, which the Scaffold's
                        // system-bar insets leave out: sideways, the camera would cover the first
                        // columns. Only what the bars didn't pad.
                        if (terminal) Modifier.fillMaxSize().consumeWindowInsets(innerPadding)
                            .windowInsetsPadding(WindowInsets.displayCutout)
                        else Modifier.fillMaxSize().consumeWindowInsets(innerPadding).imePadding(),
                ) {
                    // Never over the terminal, where it would push the grid down, and where it says
                    // nothing: it is about sessions in the background.
                    if (!notificationsAllowed && summaries.isNotEmpty() && !terminal) NotificationsOffBanner()
                    // Every screen but the terminal slides in on a push and back out on a pop. The
                    // terminal is never animated: an animation composes the old and new screens
                    // together for a moment, and two live views of one session must not overlap.
                    if (terminal) {
                        content(screen, Modifier.weight(1f))
                    } else {
                        AnimatedContent(
                            targetState = screen to navStack.size,
                            contentKey = { it.first },
                            transitionSpec = { screenTransition(pushing = targetState.second >= initialState.second) },
                            label = "screen",
                            modifier = Modifier.weight(1f),
                        ) { (current, _) -> content(current, Modifier.fillMaxSize()) }
                    }
                }
            }
            PromptDialogs(container)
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
}

/** What a connection being made can ask, whatever screen is showing. */
@Composable
private fun PromptDialogs(container: AppContainer) {
    val hostKeys by container.hostVerificationGate.pending.collectAsState()
    // Keyed: the next question starts at its top, not where the last one was scrolled to.
    hostKeys.values.firstOrNull()?.let { key(it) { HostVerificationDialog(it) } }

    val questions by container.keyboardInteractiveGate.pending.collectAsState()
    questions.values.firstOrNull()?.let { key(it) { KeyboardInteractiveDialog(it) } }

    val sessions by container.sessionManager.summaries.collectAsState()
    sessions.firstOrNull { it.askToStopForwarding }?.let {
        key(it.id) {
            StopForwardingDialog(
                session = it.label,
                onKeep = { container.sessionManager.keepForwarding(it.id) },
                onStop = { container.sessionManager.stopForwarding(it.id) },
            )
        }
    }

    // Last, so a request that comes while that question is open is on top of it, as the fingerprint prompt is.
    val securityKey by container.securityKeyGate.prompt.collectAsState()
    securityKey?.let { prompt ->
        SecurityKeyDialog(
            prompt = prompt,
            onPin = container.securityKeyGate::submitPin,
            onCancel = container.securityKeyGate::cancelPrompt,
        )
    }
}

/** A slim card that opens the setting - it never blocks anything, so a dialog would overstate it. */
@Composable
private fun NotificationsOffBanner(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Card(
        onClick = {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalReadableInset.current)
            .padding(8.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Text(
            "Notifications are off, so Caret can't show running Sessions, or tell you when one needs you. Tap to turn them on.",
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
