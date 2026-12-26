package xyz.frentzel.caret.ssh

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import com.termux.terminal.TerminalEmulator
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.net.NetworkMonitor
import xyz.frentzel.caret.core.net.localNetworkBlocked
import xyz.frentzel.caret.core.net.resolvesLocal
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.service.SessionAlerts
import xyz.frentzel.caret.service.SessionService
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.ssh.port.Prompter
import xyz.frentzel.caret.ssh.port.SshBackend

/** The known_hosts file every Session trusts. */
internal const val KNOWN_HOSTS_FILE_NAME = "known_hosts"
private const val RECONNECT_INITIAL_DELAY_MS = 2_000L
private const val RECONNECT_MAX_DELAY_MS = 30_000L
private const val STABLE_AFTER_MS = 30_000L

// How long a network change waits for a server's answer before calling the connection dead.
private const val PROBE_TIMEOUT_MS = 5_000L

private const val TAG = "SessionManager"

internal const val AGENT_OFF_FOR_TAB =
    "Agent Forwarding is off for this Session. Connect from Servers to forward again."

enum class SessionStatus { CONNECTING, CONNECTED, RECONNECTING, DISCONNECTED, FAILED }

/** Measured terminal geometry, kept alongside a session so a reconnect can allocate the same size PTY without waiting for a remeasure. */
data class TerminalSize(val cols: Int, val rows: Int, val cellWidthPx: Int, val cellHeightPx: Int)

/**
 * One row of what SessionManager.summaries publishes to the UI. [connection] is always the
 * current [SshConnection] for this id - stable while connected, replaced wholesale on a
 * reconnect (a new TCP connection means a new PTY and a new [com.termux.terminal.TerminalEmulator]
 * - there is no way to hand the old shell's buffer to a new one, so a reconnect starts a fresh
 * screen, same as any other terminal app after a dropped connection). Until it has, [screen] is the
 * old one.
 */
data class SessionSummary(
    val id: Long,
    val label: String,
    val status: SessionStatus,
    val error: String?,
    val connection: SshConnection,
    /**
     * The origin SessionCard's uptime counts from, or `null` when the session isn't connected.
     *
     * On the session rather than in the card's own `remember`: a card is composed and disposed every
     * time the user visits Sessions while the connection underneath keeps running, so card-local
     * state restarted the clock on each visit and an hour-old session read `3s` on sight.
     *
     * `elapsedRealtime`, since this is a duration - a wall clock an NTP correction can move would make
     * uptime jump or go negative. It counts through sleep, which `uptimeMillis` does not.
     */
    val connectedAtElapsedRealtime: Long?,
    /** Kept so a caller can tell which sessions share a host. */
    val hostId: Long?,
    /** True only while keys are really being offered on this connection: not refused, not dropped. */
    val agentForwarding: Boolean = false,
    /** How far the failed attempt got; set only while [status] is FAILED. */
    val trace: ConnectTrace? = null,
    /** The attempt failed because Android keeps Caret off the local network, which only the user can change. */
    val localNetworkBlocked: Boolean = false,
    /** What the target's key exchange settled on; set only while [status] is CONNECTED. */
    val negotiated: Negotiated? = null,
    /**
     * The screen to show: [connection]'s own, or while that has none (it is still being dialled, or
     * failed), the one the session had before it dropped, so what was on it can still be read.
     */
    val screen: TerminalEmulator? = connection.emulatorOrNull,
)

/**
 * Owns every open SshConnection, so rotation, fold/unfold and backgrounding never drop one.
 * SessionService keeps the process alive; this keeps the data alive, and the Activity just observes
 * [summaries].
 *
 * A new session can't call [SshConnection.connect] until the UI has measured a terminal size, cols
 * and rows being needed to allocate the PTY. [openSession] registers it and returns an id;
 * [beginConnectIfNeeded] is called once a measurement exists, and is idempotent.
 */
class SessionManager(
    private val context: Context,
    private val hostVerificationGate: HostVerificationGate,
    private val keyboardInteractiveGate: KeyboardInteractiveGate,
    private val sessionAlerts: SessionAlerts,
    private val backend: SshBackend,
    private val networkMonitor: NetworkMonitor = NetworkMonitor.NONE,
    private val signatureLog: SignatureLog = SignatureLog.None,
) {
    // Not tied to any Activity/Composition lifecycle; a coroutine launched here must keep running
    // (a reconnect backoff, a reader loop) regardless of what the UI is doing.
    // The handler is a last resort: a failure in one session's coroutine is logged, not allowed to
    // kill the process and every other session with it.
    private val managerScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "session coroutine failed", e) },
    )

    private val nextId = AtomicLong(1)
    private val entries = ConcurrentHashMap<Long, Entry>()

    /** A test seam: the tests swap in fake connections. */
    @VisibleForTesting
    internal var connectionFactory: (Long) -> SshConnection = ::newConnection

    /** First backoff delay after a drop; a test seam so the reconnect tests need not wait. */
    @VisibleForTesting
    internal var reconnectInitialDelayMs: Long = RECONNECT_INITIAL_DELAY_MS

    /** Whether Android's missing permission can be why this address didn't answer; a test seam. */
    @VisibleForTesting
    internal var networkBlocked: (host: String) -> Boolean = { localNetworkBlocked(context) && resolvesLocal(it) }

    /** How long a connection must last for a drop to be retried at once again; a test seam. */
    @VisibleForTesting
    internal var stableAfterMs: Long = STABLE_AFTER_MS

    private val _summaries = MutableStateFlow<List<SessionSummary>>(emptyList())
    val summaries: StateFlow<List<SessionSummary>> = _summaries


    // Every open session's terminal fills the same screen area, so once any one of them has been
    // measured, a brand-new session can reuse that size immediately - see openSession's doc for why
    // this matters beyond a nice-to-have.
    @Volatile
    private var lastKnownSize: TerminalSize? = null

    /** The session the user is looking at, if any. Set by the terminal screen while it is showing. */
    @Volatile
    var shownSessionId: Long? = null
        set(value) {
            field = value
            if (value != null) sessionAlerts.bellSeen(value)
        }

    private class Entry(
        val id: Long,
        // Replaced, with the label, by a manual retry of a saved server: see reconnectNow.
        @Volatile var spec: ConnectionSpec,
        @Volatile var label: String,
        // Outlives a drop so a reconnect re-forwards without asking again, and dies with
        // the tab. Not on [spec], which the background resolver builds too.
        @Volatile var agentKeys: List<AgentKey>,
        @Volatile var connection: SshConnection,
        @Volatile var status: SessionStatus,
        @Volatile var error: String? = null,
        @Volatile var localNetworkBlocked: Boolean = false,
        // The last connection's screen, kept while a new one is dialled: see SessionSummary.screen.
        @Volatile var lastScreen: TerminalEmulator? = null,
        // Published as SessionSummary.connectedAtElapsedRealtime: see that field's doc for why the
        // connect instant is session state instead of the uptime card's own remember. Set only
        // where `status` is promoted to CONNECTED, and cleared everywhere `status` leaves it, so
        // "non-null" and "connected" can never disagree.
        @Volatile var connectedAtElapsedRealtime: Long? = null,
        @Volatile var lastSize: TerminalSize? = null,
        @Volatile var started: Boolean = false,
        // Gates clearing agentKeys on failure: a failed first connect never had a consenting
        // session to keep them for, but a drop followed by failed retries still does.
        @Volatile var connectedOnce: Boolean = false,
        // One notice per entry: a refusing server is asked again on every reconnect.
        @Volatile var refusalNoticed: Boolean = false,
        // Per attempt, unlike refusalNoticed: the marker must follow what this connection got.
        @Volatile var agentRefused: Boolean = false,
        // Set when another attempt would fail the same way: a signature the user refused or let time
        // out, a host key they refused, or a login the server rejected. Retrying would only prompt
        // again, or count towards the server banning this address.
        @Volatile var retryPointless: Boolean = false,
        @Volatile var backoffJob: Job? = null,
        // The wait before the next reconnect. Grows across drops too, until a connection has lasted
        // [stableAfterMs]: a server that ends every login at once must not be dialled without pause.
        @Volatile var retryDelayMs: Long,
        // True only while reconnectWithBackoff sleeps between attempts: a network change may cut
        // that sleep short, but never an attempt already dialling.
        @Volatile var waitingToRetry: Boolean = false,
        // Bumped at the start of every attemptConnect() (a fresh connect or a reconnect) and again
        // by handleDisconnected(): see attemptConnect's comment on why this exists.
        val generation: AtomicLong = AtomicLong(0),
    )

    /**
     * Connects immediately if any other session has already measured a terminal size.
     *
     * Sessions #2 and #3 must not wait to be selected first: SessionsScreen only ever composes a
     * terminal for the selected session id, so one that is never selected would never get an
     * `onMeasured` callback and would sit in CONNECTING forever. Only the process's very first session
     * has no size to reuse, and with one session that session is by definition the one on screen.
     */
    internal fun openSession(spec: ConnectionSpec, agentKeys: List<AgentKey> = emptyList()): Long {
        val id = nextId.getAndIncrement()
        val connection = connectionFactory(id)
        // Always includes the port, non-default or otherwise: two sessions to the same host on
        // different ports are otherwise distinguishable only by status glyph, which the list pane
        // makes worse by showing several sessions side by side.
        entries[id] = Entry(
            id,
            spec,
            spec.label,
            agentKeys.toList(),
            connection,
            SessionStatus.CONNECTING,
            retryDelayMs = reconnectInitialDelayMs,
        )
        publish()
        // The entry above is visible before this starts the service, so if SessionService's
        // onCreate races ahead of openSession's caller, it still observes a non-empty list.
        try {
            ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
        } catch (e: IllegalStateException) {
            // Android refuses once the app is off the screen. Nothing would keep the session alive.
            closeSession(id)
            throw IllegalStateException("Android didn't let Caret start a Session from the background. Open Caret and connect again.", e)
        }
        lastKnownSize?.let { size ->
            beginConnectIfNeeded(
                id,
                size.cols,
                size.rows,
                size.cellWidthPx,
                size.cellHeightPx
            )
        }
        return id
    }

    /** No-op after the first call for a given [id] (across recomposition, rotation, a reused cached size, ...) - see class doc. */
    fun beginConnectIfNeeded(id: Long, cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
        val entry = entries[id] ?: return
        synchronized(entry) {
            if (entry.started) return
            entry.started = true
        }
        val size = TerminalSize(cols, rows, cellWidthPx, cellHeightPx)
        entry.lastSize = size
        lastKnownSize = size
        managerScope.launch { attemptConnect(entry) }
    }

    /** Records the latest measured size so a future reconnect allocates a PTY at the right geometry, and so the next new session (see [openSession]) can reuse it. */
    fun updateSize(id: Long, cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
        val size = TerminalSize(cols, rows, cellWidthPx, cellHeightPx)
        entries[id]?.lastSize = size
        lastKnownSize = size
    }

    /**
     * Manual retry for a session sitting in DISCONNECTED or FAILED. [freshSpec] is the saved server as
     * it is now, so what the user just corrected in its settings is what is dialled. Of the Keys this
     * Session forwards, only those [stillForwarded] returns stay; none is ever added.
     */
    internal fun reconnectNow(id: Long, freshSpec: ConnectionSpec? = null, stillForwarded: (AgentKey) -> AgentKey? = { it }) {
        val entry = entries[id] ?: return
        // Claimed under the lock, before the coroutine starts: a second tap in that window would
        // otherwise see FAILED still and start a second connection.
        synchronized(entry) {
            if (entry.status == SessionStatus.CONNECTING || entry.status == SessionStatus.RECONNECTING || entry.status == SessionStatus.CONNECTED) return
            entry.status = SessionStatus.CONNECTING
            if (freshSpec != null) {
                entry.spec = freshSpec
                entry.label = freshSpec.label
            }
            entry.agentKeys = entry.agentKeys.mapNotNull(stillForwarded)
        }
        publish()
        entry.retryDelayMs = reconnectInitialDelayMs
        entry.backoffJob?.cancel()
        replaceConnection(entry)
        if (discardIfClosed(entry)) return
        managerScope.launch { attemptConnect(entry) }
    }

    /** Swaps the old, dead connection for a fresh one to dial, keeping its screen to look at. */
    private fun replaceConnection(entry: Entry) {
        entry.lastScreen = entry.connection.emulatorOrNull ?: entry.lastScreen
        entry.connection.disconnect()
        entry.connection = connectionFactory(entry.id)
    }

    /**
     * For a connection created after [closeSession] may have run: that close disconnected the old
     * one, so this one would otherwise connect with no tab to show it.
     */
    private fun discardIfClosed(entry: Entry): Boolean {
        if (entries[entry.id] === entry) return false
        entry.connection.disconnect()
        return true
    }

    /**
     * Tears down and forgets one session. Also a path that can unblock a keyboard-interactive prompt
     * still on screen for this session: attemptConnect()'s own finally can't run while that prompt is
     * pending, because the coroutine sitting in connect() is the very one that's blocked waiting on it:
     * see KeyboardInteractiveGate.cancel's doc. Calling cancel() here, from outside that blocked
     * coroutine, is what actually completes the deferred and frees it. KeyboardInteractiveDialog's own
     * Cancel button reaches the same gate, so this is not the only way out:
     * just the one that also tears down the session rather than merely dismissing the prompt.
     */
    fun closeSession(id: Long) {
        val entry = entries.remove(id) ?: return
        // An attempt still unwinding says nothing more, or an alert could outlive the tab.
        synchronized(entry) { entry.generation.incrementAndGet() }
        sessionAlerts.forget(id)
        entry.backoffJob?.cancel()
        entry.agentKeys = emptyList()
        entry.connection.disconnect()
        hostVerificationGate.cancelSession(id)
        signApprovalsOf(entry.spec.authMethod, entry.spec.proxyHops).firstOrNull()?.gate?.cancel(entry.connection)
        securityKeysOf(entry.spec.authMethod, entry.spec.proxyHops).firstOrNull()?.gate?.cancel(entry.connection)
        cancelQuestions(entry.spec.prompters(entry.label))
        publish()
    }

    /**
     * Takes the forwarded Keys back and keeps the Session: a waiting request is refused, and a reconnect
     * doesn't forward them again.
     */
    fun stopForwarding(id: Long) {
        val entry = entries[id] ?: return
        // First, or a reconnect starting now would still be given them.
        synchronized(entry) { entry.agentKeys = emptyList() }
        entry.connection.stopForwarding()
        publish()
    }

    private fun cancelQuestions(prompters: List<Pair<Prompter, String>>) = prompters.forEach { (prompter, _) -> keyboardInteractiveGate.cancel(prompter) }

    /** The persistent notification's "disconnect all" action, and used when the user explicitly wants a clean slate. */
    fun disconnectAll() {
        entries.keys.forEach { closeSession(it) }
    }

    private fun newConnection(id: Long): SshConnection =
        SshConnection(
            managerScope,
            context,
            backend,
            onDisconnected = { clean -> handleDisconnected(id, clean) },
            onAgentForwardingRefused = { handleAgentForwardingRefused(id) },
            // Only the session being looked at: one in the background could otherwise replace what
            // the user copied elsewhere, with nothing on screen to show for it.
            mayWriteClipboard = { shownSessionId == id },
            signatureLog = signatureLog.forSession(id),
            awayNotice = { prompt -> entries[id]?.let { sessionAlerts.awayNotice(id, it.label, prompt) } },
            ringAway = { entries[id]?.let { sessionAlerts.rang(id, it.label) } ?: false },
        )

    internal fun handleAgentForwardingRefused(id: Long) {
        val entry = entries[id] ?: return
        entry.agentRefused = true
        publish()
        if (entry.refusalNoticed) return
        entry.refusalNoticed = true
        sessionAlerts.notice(id, entry.label, "The server refused Agent Forwarding. Connected without it.")
    }

    // connect() starts the reader coroutine before it returns, so a shell that ends or a socket that
    // drops in that window can call handleDisconnected() concurrently, before this sets CONNECTED.
    // Unguarded, that write lands after the DISCONNECTED one and overwrites it, leaving a dead
    // session showing connected forever with no reader and no backoff.
    //
    // myGeneration is snapshotted before
    // connect(); handleDisconnected() bumps it, so the promotion only lands if nothing intervened.
    // Both hold the entry's lock over the bump or the check and what they write after it.
    //
    // [retry] is one of reconnectWithBackoff's: the session stays RECONNECTING throughout, unless
    // another try would be pointless. It is one long wait to the user, not a failure per attempt.
    private suspend fun attemptConnect(entry: Entry, retry: Boolean = false) {
        val size = entry.lastSize ?: return
        val spec = entry.spec
        val prompters = spec.prompters(entry.label)
        val myGeneration = entry.generation.incrementAndGet()
        entry.status = if (retry) SessionStatus.RECONNECTING else SessionStatus.CONNECTING
        if (!retry) entry.error = null
        entry.agentRefused = false
        entry.retryPointless = false
        entry.localNetworkBlocked = false
        // A reconnect is a new connection, so its uptime starts over instead of counting through
        // the gap: see SessionSummary.connectedAtElapsedRealtime.
        entry.connectedAtElapsedRealtime = null
        publish()
        val knownHosts = TofuKnownHostsVerifier(
            File(context.filesDir, KNOWN_HOSTS_FILE_NAME),
            hostVerificationGate,
            entry.id,
            entry.label,
            onNotSaved = {
                sessionAlerts.notice(entry.id, entry.label, "Couldn't save this server's Host Key, so Caret will ask about it again.")
            },
        )
        // Re-labelled on every attempt (including reconnects), since cancel() below clears it - see
        // KeyboardInteractiveGate.label's doc.
        prompters.forEach { (prompter, asking) -> keyboardInteractiveGate.label(prompter, asking) }
        // Read fresh on every attempt, so a Settings edit made while disconnected applies on reconnect.
        val profile = TerminalProfilePreferences.get(context)
        try {
            entry.connection.connect(
                spec.hostname,
                spec.port,
                spec.username,
                spec.authMethod,
                knownHosts,
                size.cols,
                size.rows,
                cellWidthPx = size.cellWidthPx,
                cellHeightPx = size.cellHeightPx,
                hops = spec.proxyHops,
                agentKeys = entry.agentKeys,
                policy = spec.policy,
            )
            if (discardIfClosed(entry)) return
            synchronized(entry) {
                if (entry.generation.get() == myGeneration) {
                    entry.status = SessionStatus.CONNECTED
                    entry.connectedOnce = true
                    entry.lastScreen = null
                    entry.error = null
                    // Same generation guard as the status write it accompanies: a stale attempt that
                    // loses the CONNECTED race must not leave a connect instant behind either, or a
                    // dead session would show a running clock.
                    entry.connectedAtElapsedRealtime = SystemClock.elapsedRealtime()
                    // No-ops unless this session was reported dropped, so a first connect stays quiet.
                    sessionAlerts.reconnected(entry.id, entry.label)
                }
            }
            // The terminal may have been resized while this connected (keyboard, rotation), and
            // resize() does nothing before the emulator exists.
            val latest = entry.lastSize
            if (latest != null && latest != size) {
                entry.connection.resize(latest.cols, latest.rows, latest.cellWidthPx, latest.cellHeightPx)
            }
        } catch (e: Exception) {
            // This coroutine was cancelled: closed, or replaced by a newer attempt that speaks for
            // the entry now. A cancellation from inside the connection is a failure like any other.
            currentCoroutineContext().ensureActive()
            // Looks a name up, so not under the lock, and only for a failure it can explain.
            val blocked = !retry && mayBeLocalNetworkBlock(e, entry.connection.connectTrace) &&
                withContext(Dispatchers.IO) { networkBlocked(spec.proxyHops.firstOrNull()?.hostname ?: spec.hostname) }
            synchronized(entry) {
                // Only the current attempt speaks for the entry: a stale one failing late must not stop
                // the reconnect loop that replaced it (retryPointless) or take its agent keys away.
                if (entry.generation.get() == myGeneration) {
                    entry.retryPointless = e.makesRetryPointless()
                    val droppedKeys = !entry.connectedOnce && entry.agentKeys.isNotEmpty()
                    if (droppedKeys) entry.agentKeys = emptyList()
                    if (!retry || entry.retryPointless) {
                        entry.status = SessionStatus.FAILED
                        entry.localNetworkBlocked = blocked
                        // On the error line the user is reading: a notice here can sit behind the keyboard.
                        entry.error = (if (blocked) LOCAL_NETWORK_BLOCKED else describeConnectFailure(e, entry.failedLogin())) +
                                if (droppedKeys) "\n$AGENT_OFF_FOR_TAB" else ""
                        // The notification still says it is reconnecting.
                        if (retry) sessionAlerts.stopped(entry.id, entry.label, e.stopReason())
                    }
                }
            }
        } finally {
            // The attempt is over one way or another - see HostVerificationGate's class doc.
            knownHosts.cancel()
            // Same reasoning, for the keyboard-interactive prompt dialog: see
            // KeyboardInteractiveGate's class doc.
            cancelQuestions(prompters)
        }
        publish()
    }

    /** The login of the machine the last attempt failed at: a Jump Host's, or the server's own. */
    private fun Entry.failedLogin(): AuthMethod {
        val failedAt = connection.connectTrace?.hops?.indexOfFirst { it.failed } ?: -1
        return spec.proxyHops.getOrNull(failedAt)?.authMethod ?: spec.authMethod
    }

    private fun handleDisconnected(id: Long, clean: Boolean) {
        val entry = entries[id] ?: return
        synchronized(entry) {
            if (entries[id] !== entry) return // closed meanwhile
            entry.generation.incrementAndGet() // invalidate any attemptConnect() still unwinding for this connection - see its comment
            // Not connected any more, so there is no uptime to show: see SessionSummary
            // .connectedAtElapsedRealtime. attemptConnect() clears this too, but a drop that never gets
            // as far as a retry (a clean exit) has no attemptConnect() coming.
            val connectedAt = entry.connectedAtElapsedRealtime
            if (connectedAt != null && SystemClock.elapsedRealtime() - connectedAt >= stableAfterMs) {
                entry.retryDelayMs = reconnectInitialDelayMs
            }
            entry.connectedAtElapsedRealtime = null
            if (clean) {
                entry.status = SessionStatus.DISCONNECTED
                entry.error = null
                sessionAlerts.forget(id)
            } else {
                entry.status = SessionStatus.RECONNECTING
                entry.error = "Connection lost, reconnecting"
                sessionAlerts.dropped(id, entry.label)
            }
        }
        publish()
        if (!clean) {
            // Cancel any backoff loop already in flight before starting a new one. Without this, a
            // connection that drops again mid-reconnect fires this path a second time while the
            // first loop is still retrying, and nothing else deduplicates the two.
            entry.backoffJob?.cancel()
            entry.backoffJob = managerScope.launch { reconnectWithBackoff(entry) }
        }
    }

    init {
        // For the manager's lifetime, which is the process's: with no sessions it does nothing.
        networkMonitor.start(::onNetworkChanged)
    }

    /**
     * The phone's default network changed, so a connection made over the old one may be dead
     * without either end knowing. Each CONNECTED session is probed now (a dead one is handled as a
     * drop, seconds instead of the missed keepalives later), and a session waiting out a reconnect
     * backoff retries now. FAILED sessions wait for the user's Retry.
     */
    @VisibleForTesting
    internal fun onNetworkChanged() {
        for (entry in entries.values) {
            when (entry.status) {
                SessionStatus.CONNECTED -> {
                    val connection = entry.connection
                    val generation = entry.generation.get()
                    managerScope.launch {
                        if (connection.probe(PROBE_TIMEOUT_MS)) return@launch
                        // Still the same connection, untouched since the probe began?
                        if (entries[entry.id] !== entry || entry.connection !== connection) return@launch
                        if (entry.status != SessionStatus.CONNECTED || entry.generation.get() != generation) return@launch
                        connection.disconnect() // suppresses its own onDisconnected
                        handleDisconnected(entry.id, clean = false)
                    }
                }
                SessionStatus.RECONNECTING -> retryIfWaiting(entry)
                else -> {}
            }
        }
    }

    /**
     * Caret is on screen: a Session waiting out a reconnect backoff retries now. One whose Key asks
     * for a fingerprint has failed every retry since the screen went away, for want of it.
     */
    fun retryWaiting() = entries.values.forEach(::retryIfWaiting)

    private fun retryIfWaiting(entry: Entry) {
        if (entry.status != SessionStatus.RECONNECTING || !entry.waitingToRetry) return
        entry.backoffJob?.cancel()
        entry.retryDelayMs = reconnectInitialDelayMs
        entry.backoffJob = managerScope.launch { reconnectWithBackoff(entry, firstDelayMs = 0) }
    }

    /**
     * Exponential backoff, capped, for as long as [entries] still holds this id and nothing else has
     * intervened. With no network at all it doesn't dial: [onNetworkChanged] cuts the wait short when
     * one appears, and looking again now and then covers a phone that didn't say.
     */
    private suspend fun reconnectWithBackoff(entry: Entry, firstDelayMs: Long = entry.retryDelayMs) {
        var wait = firstDelayMs
        while (true) {
            entry.waitingToRetry = true
            try {
                delay(wait)
                while (!networkMonitor.isOnline()) {
                    delay(RECONNECT_MAX_DELAY_MS)
                    entry.retryDelayMs = reconnectInitialDelayMs
                }
            } finally {
                entry.waitingToRetry = false
            }
            if (entries[entry.id] !== entry) return // closed, or replaced by a manual reconnect
            if (entry.status != SessionStatus.RECONNECTING) return
            entry.retryDelayMs = (entry.retryDelayMs * 2).coerceAtMost(RECONNECT_MAX_DELAY_MS)
            replaceConnection(entry)
            if (discardIfClosed(entry)) return
            attemptConnect(entry, retry = true)
            // Connected, failed for good, or connected and already ended by an `exit`.
            if (entry.status != SessionStatus.RECONNECTING) return
            wait = entry.retryDelayMs
        }
    }

    // Synchronized: two threads publishing at once could otherwise store the older snapshot last,
    // bringing back a closed tab or a stale status.
    @Synchronized
    private fun publish() {
        _summaries.value =
            // A copy first: sortedBy throws if the only session is closed while it copies.
            ArrayList(entries.values).sortedBy { it.id }
                .map {
                    SessionSummary(
                        it.id,
                        it.label,
                        it.status,
                        it.error,
                        it.connection,
                        it.connectedAtElapsedRealtime,
                        it.spec.hostId,
                        it.status == SessionStatus.CONNECTED && it.agentKeys.isNotEmpty() && !it.agentRefused,
                        if (it.status == SessionStatus.FAILED) it.connection.connectTrace else null,
                        it.status == SessionStatus.FAILED && it.localNetworkBlocked,
                        if (it.status == SessionStatus.CONNECTED) it.connection.negotiated else null,
                        it.connection.emulatorOrNull ?: it.lastScreen,
                    )
                }
    }
}
