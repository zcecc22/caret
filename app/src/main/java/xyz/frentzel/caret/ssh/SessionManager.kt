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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.net.NetworkMonitor
import xyz.frentzel.caret.core.net.localNetworkBlocked
import xyz.frentzel.caret.core.net.resolvesLocal
import xyz.frentzel.caret.service.SessionAlerts
import xyz.frentzel.caret.service.SessionService
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.ssh.port.Prompter
import xyz.frentzel.caret.ssh.port.SshBackend

/** The known_hosts file every Session trusts. */
internal const val KNOWN_HOSTS_FILE_NAME = "known_hosts"
private const val RECONNECT_INITIAL_DELAY_MS = 2_000L
private const val STABLE_AFTER_MS = 30_000L

// How long a network change waits for a server's answer before calling the connection dead.
private const val PROBE_TIMEOUT_MS = 5_000L

// With no network, how often to look for one again: for a phone that didn't say it is back.
private const val LOOK_FOR_NETWORK_MS = 30_000L

private const val TAG = "SessionManager"

enum class SessionStatus { CONNECTING, CONNECTED, RECONNECTING, FAILED }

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
    /** The user just refused a request of this Session's agent: ask whether to stop forwarding altogether. */
    val askToStopForwarding: Boolean = false,
    /** How far the failed attempt got; set only while [status] is FAILED. */
    val trace: ConnectTrace? = null,
    /** The attempt failed because Android keeps Caret off the local network, which only the user can change. */
    val localNetworkBlocked: Boolean = false,
    /** Between two tries of a reconnect, so another can start now; [error] says why the last one failed. */
    val waitingToRetry: Boolean = false,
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
 *
 * Each Session is one [LiveSession], and [change] is the only place it is replaced, under the Session's
 * lock. Whatever wants a change says there what it expects to find: a connection reports together with
 * itself, a timer with the wait it is for. What comes late finds something else, and does nothing.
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
    private val sessions = ConcurrentHashMap<Long, Session>()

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
    // measured, a brand-new session can reuse that size immediately - see openSession.
    @Volatile
    private var lastKnownSize: TerminalSize? = null

    /** The session the user is looking at, if any. Set by the terminal screen while it is showing. */
    @Volatile
    var shownSessionId: Long? = null
        set(value) {
            field = value
            if (value != null) sessionAlerts.bellSeen(value)
        }

    /** The lock of one Session, and what is under it. */
    private class Session(first: LiveSession) {
        @Volatile var now: LiveSession = first

        /** Ends the wait of [SessionState.Waiting]. Guarded by the lock. */
        var timer: Job? = null
    }

    /**
     * The only place a Session changes. [next] gets it as it is and returns what it becomes, or null to
     * leave it, all in one step. It must be quick: alerts are sent from inside, so that they come in the
     * order of the changes, but nothing that blocks. Null if nothing changed.
     */
    private inline fun Session.change(next: (LiveSession) -> LiveSession?): LiveSession? {
        val changed = synchronized(this) {
            if (now.state == SessionState.Closed) return null
            next(now)?.also {
                if (it.state !is SessionState.Waiting) timer?.cancel()
                now = it
            }
        }
        if (changed != null) publish()
        return changed
    }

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
        sessions[id] = Session(LiveSession(id, spec, agentKeys.toList(), connectionFactory(id)))
        publish()
        // Published before this starts the service, whose onCreate must find a non-empty list.
        try {
            ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
        } catch (e: IllegalStateException) {
            // Android refuses once the app is off the screen. Nothing would keep the session alive.
            closeSession(id)
            throw IllegalStateException("Android didn't let Caret start a Session from the background. Open Caret and connect again.", e)
        }
        lastKnownSize?.let { beginConnectIfNeeded(id, it.cols, it.rows, it.cellWidthPx, it.cellHeightPx) }
        return id
    }

    /** Only the first call for [id] does anything (there is one per recomposition, rotation, reused size): see the class doc. */
    fun beginConnectIfNeeded(id: Long, cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
        val session = sessions[id] ?: return
        val size = TerminalSize(cols, rows, cellWidthPx, cellHeightPx)
        val dialled = session.change {
            if (it.state == SessionState.Unmeasured) it.copy(size = size, state = SessionState.Dialling(retry = false)) else null
        } ?: return
        lastKnownSize = size
        managerScope.launch { dial(session, dialled, size) }
    }

    /** Records the latest measured size, for the PTY of a reconnect and of the next new session (see [openSession]). */
    fun updateSize(id: Long, cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) {
        val size = TerminalSize(cols, rows, cellWidthPx, cellHeightPx)
        sessions[id]?.change { it.copy(size = size) }
        lastKnownSize = size
    }

    /**
     * The user's retry, of a Session that failed, or waits to reconnect. [freshSpec] is the saved
     * server as it is now, so what the user just corrected in its settings is what is dialled. Of the
     * Keys this Session forwards, only those [stillForwarded] returns stay; none is ever added.
     *
     * The wait can have run out while the user unlocked the login: a [freshSpec] then replaces the try
     * that started, which dials what was saved before.
     */
    internal fun reconnectNow(id: Long, freshSpec: ConnectionSpec? = null, stillForwarded: (AgentKey) -> AgentKey? = { it }) {
        redial(sessions[id] ?: return, startOver = true) { now ->
            when (now.state) {
                is SessionState.Failed, is SessionState.Waiting ->
                    now.copy(spec = freshSpec ?: now.spec, agentKeys = now.agentKeys.mapNotNull(stillForwarded))
                is SessionState.Dialling ->
                    if (!now.state.retry || freshSpec == null) null
                    else now.copy(spec = freshSpec, agentKeys = now.agentKeys.mapNotNull(stillForwarded))
                else -> null
            }
        }
    }

    /**
     * Swaps the dead connection for a new one and dials it, if [claim] agrees: it returns the Session to
     * go on with, or null. [startOver]: the waits before later tries are short again.
     */
    private fun redial(session: Session, startOver: Boolean, claim: (LiveSession) -> LiveSession?) {
        var before: LiveSession? = null
        val dialled = session.change { now ->
            val claimed = claim(now) ?: return@change null
            before = now
            val reconnecting = now.state.status == SessionStatus.RECONNECTING
            claimed.copy(
                lastScreen = now.connection.emulatorOrNull ?: now.lastScreen,
                connection = connectionFactory(now.id),
                agentRefused = false,
                requestDeclined = false,
                // Only a reconnect goes on after this try. From a failure the next drop is a first one.
                backoff = if (!reconnecting) null else if (startOver) newBackoff() else now.backoff,
                state = SessionState.Dialling(retry = reconnecting, reason = if (reconnecting) now.summary().error else null),
            )
        } ?: return
        before?.let(::end)
        managerScope.launch { dial(session, dialled, dialled.size ?: return@launch) }
    }

    private fun newBackoff() = Backoff(reconnectInitialDelayMs, SystemClock.elapsedRealtime())

    /** Tears down and forgets one session. */
    fun closeSession(id: Long) {
        close(sessions[id] ?: return) { true }
    }

    /** Closes [session] if [agreed], asked in the same step: a connection's end must not close the one after it. */
    private fun close(session: Session, agreed: (LiveSession) -> Boolean) {
        var last: LiveSession? = null
        session.change { now ->
            if (!agreed(now)) return@change null
            last = now
            sessionAlerts.forget(now.id)
            now.copy(agentKeys = emptyList(), state = SessionState.Closed)
        }
        val over = last ?: return
        sessions.remove(over.id)
        end(over)
    }

    /**
     * Ends the connection of [over], a Session as it was, and what it was asking: the attempt that asked
     * is blocked until it is answered, and couldn't end it itself.
     */
    private fun end(over: LiveSession) {
        over.connection.disconnect()
        hostVerificationGate.cancelSession(over.id)
        signApprovalsOf(over.spec.authMethod, over.spec.proxyHops).firstOrNull()?.gate?.cancel(over.connection)
        securityKeysOf(over.spec.authMethod, over.spec.proxyHops).firstOrNull()?.gate?.cancel(over.connection)
        cancelQuestions(over.spec.prompters(over.label))
    }

    /**
     * Takes the forwarded Keys back and keeps the Session: a waiting request is refused, and a reconnect
     * doesn't forward them again.
     */
    fun stopForwarding(id: Long) {
        // Whoever dials after this change has no Keys, and whoever dialled before it is told here.
        sessions[id]?.change { it.copy(agentKeys = emptyList()) }?.connection?.stopForwarding()
    }

    /** The user refused one request, and lets the server go on asking. */
    fun keepForwarding(id: Long) {
        sessions[id]?.change { it.copy(requestDeclined = false) }?.connection?.keepForwarding()
    }

    private fun cancelQuestions(prompters: List<Pair<Prompter, String>>) = prompters.forEach { (prompter, _) -> keyboardInteractiveGate.cancel(prompter) }

    /** The persistent notification's "disconnect all" action, and used when the user explicitly wants a clean slate. */
    fun disconnectAll() {
        sessions.keys.forEach { closeSession(it) }
    }

    private fun newConnection(id: Long): SshConnection {
        // Its callbacks name it, and none comes before connect().
        lateinit var connection: SshConnection
        connection = SshConnection(
            managerScope,
            context,
            backend,
            onDisconnected = { clean -> onDisconnected(id, connection, clean) },
            onAgentForwardingRefused = { onAgentForwardingRefused(id, connection) },
            // Only the session being looked at: one in the background could otherwise replace what
            // the user copied elsewhere, with nothing on screen to show for it.
            mayWriteClipboard = { shownSessionId == id },
            signatureLog = signatureLog.forSession(id),
            awayNotice = { prompt -> sessions[id]?.let { sessionAlerts.awayNotice(id, it.now.label, prompt) } },
            ringAway = { sessions[id]?.let { sessionAlerts.rang(id, it.now.label) } ?: false },
            onRequestDeclined = { onRequestDeclined(id, connection) },
        )
        return connection
    }

    @VisibleForTesting
    internal fun onRequestDeclined(id: Long, connection: SshConnection) {
        sessions[id]?.change { now -> if (now.connection === connection) now.copy(requestDeclined = true) else null }
    }

    @VisibleForTesting
    internal fun onAgentForwardingRefused(id: Long, connection: SshConnection) {
        sessions[id]?.change { now ->
            if (now.connection !== connection) return@change null
            if (!now.refusalNoticed) sessionAlerts.notice(id, now.label, "The Server refused Agent Forwarding. Connected without it.")
            now.copy(agentRefused = true, refusalNoticed = true)
        }
    }

    /** Makes the connection of [dialled], a Session just set to Dialling, and says how it went if that still matters. */
    private suspend fun dial(session: Session, dialled: LiveSession, size: TerminalSize) {
        val spec = dialled.spec
        val connection = dialled.connection
        val prompters = spec.prompters(dialled.label)
        val knownHosts = TofuKnownHostsVerifier(
            File(context.filesDir, KNOWN_HOSTS_FILE_NAME),
            hostVerificationGate,
            dialled.id,
            dialled.label,
            onNotSaved = {
                sessionAlerts.notice(dialled.id, dialled.label, "Couldn't save this Server's Host Key, so Caret will ask about it again.")
            },
        )
        // Closed before this coroutine ran: nothing to dial, and nobody left to answer a question.
        if (!session.now.isDialling(connection)) return
        // On every attempt, since cancelling below clears it: see KeyboardInteractiveGate.label.
        prompters.forEach { (prompter, asking) -> keyboardInteractiveGate.label(prompter, asking) }
        try {
            connection.connect(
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
                agentKeys = dialled.agentKeys,
                policy = spec.policy,
            )
            connected(session, connection, size)
        } catch (e: Exception) {
            failed(session, connection, e)
        } finally {
            // The attempt is over one way or another, so its questions are too.
            knownHosts.cancel()
            cancelQuestions(prompters)
        }
    }

    /** Whether [connection] is still the one being made. Its Shell can end before connect() has returned. */
    private fun LiveSession.isDialling(connection: SshConnection) = this.connection === connection && state is SessionState.Dialling

    private suspend fun connected(session: Session, connection: SshConnection, size: TerminalSize) {
        val live = session.change { now ->
            if (!now.isDialling(connection)) return@change null
            // Does nothing unless this session was reported dropped, so a first connect stays quiet.
            sessionAlerts.reconnected(now.id, now.label)
            now.copy(lastScreen = null, state = SessionState.Connected(SystemClock.elapsedRealtime()))
        }
        if (live == null) {
            // Closed or already over: nobody else would end it.
            connection.disconnect()
            return
        }
        // The terminal may have been resized while this connected (keyboard, rotation), and resize()
        // does nothing before the emulator exists.
        live.size?.takeIf { it != size }?.let { connection.resize(it.cols, it.rows, it.cellWidthPx, it.cellHeightPx) }
    }

    private suspend fun failed(session: Session, connection: SshConnection, e: Exception) {
        val before = session.now
        val state = before.state
        // Looks a name up, so not under the lock, and only for a failure it can explain.
        val blocked = before.isDialling(connection) && state is SessionState.Dialling && !state.retry &&
            mayBeLocalNetworkBlock(e, connection.connectTrace) &&
            withContext(Dispatchers.IO) { networkBlocked(before.spec.proxyHops.firstOrNull()?.hostname ?: before.spec.hostname) }
        session.change { now ->
            val dialling = now.state
            if (!now.isDialling(connection) || dialling !is SessionState.Dialling) return@change null
            val error = if (blocked) LOCAL_NETWORK_BLOCKED else describeConnectFailure(e, now.failedLogin())
            if (dialling.retry && !e.makesRetryPointless()) return@change session.waitToRetry(now, error, now.backoff?.next())
            // The notification still says it is reconnecting.
            if (dialling.retry) sessionAlerts.stopped(now.id, now.label, e.stopReason())
            now.copy(state = SessionState.Failed(error, blocked))
        }
    }

    /** The login of the machine the last attempt failed at: a Jump Host's, or the server's own. */
    private fun LiveSession.failedLogin(): AuthMethod {
        val failedAt = connection.connectTrace?.hops?.indexOfFirst { it.failed } ?: -1
        return spec.proxyHops.getOrNull(failedAt)?.authMethod ?: spec.authMethod
    }

    /** [connection]'s Shell ended ([clean]), which closes the Session, or its transport did, which reconnects it. */
    @VisibleForTesting
    internal fun onDisconnected(id: Long, connection: SshConnection, clean: Boolean) {
        val session = sessions[id] ?: return
        fun isCurrent(now: LiveSession) =
            now.connection === connection && (now.state is SessionState.Dialling || now.state is SessionState.Connected)
        if (clean) return close(session, ::isCurrent)
        session.change { now ->
            if (!isCurrent(now)) return@change null
            val state = now.state
            sessionAlerts.dropped(id, now.label)
            // Goes on from drop to drop until a connection has lasted: a server that ends every login
            // at once must not be dialled without pause.
            val lasted = state is SessionState.Connected && SystemClock.elapsedRealtime() - state.since >= stableAfterMs
            session.waitToRetry(now, "Connection lost.", if (lasted) null else now.backoff?.next())
        }
    }

    /** Only from inside [change]: the timer must belong to the wait it is started with. */
    private fun Session.waitToRetry(now: LiveSession, reason: String, backoff: Backoff?): LiveSession {
        val waits = backoff ?: newBackoff()
        val waiting = SessionState.Waiting(reason)
        timer?.cancel()
        timer = managerScope.launch {
            delay(waits.waitMs(SystemClock.elapsedRealtime()))
            // With no network at all it doesn't dial. onNetworkChanged ends the wait when one appears.
            var offline = false
            while (!networkMonitor.isOnline()) {
                offline = true
                delay(LOOK_FOR_NETWORK_MS)
            }
            redial(this@waitToRetry, startOver = offline) { it.takeIf { it.state === waiting } }
        }
        return now.copy(backoff = waits, state = waiting)
    }

    init {
        // For the manager's lifetime, which is the process's: with no sessions it does nothing.
        networkMonitor.start(::onNetworkChanged)
    }

    /**
     * The phone's default network changed, so a connection made over the old one may be dead
     * without either end knowing. Each CONNECTED session is probed now (a dead one is handled as a
     * drop, seconds instead of the missed keepalives later), and a session waiting to reconnect
     * retries now. FAILED sessions wait for the user's Retry.
     */
    @VisibleForTesting
    internal fun onNetworkChanged() {
        for (session in sessions.values) {
            val now = session.now
            if (now.state is SessionState.Connected) managerScope.launch {
                if (now.connection.probe(PROBE_TIMEOUT_MS)) return@launch
                now.connection.disconnect() // suppresses its own onDisconnected
                onDisconnected(now.id, now.connection, clean = false)
            } else retryIfWaiting(session)
        }
    }

    /**
     * Caret is on screen: a Session waiting to reconnect retries now. One whose Key asks for a
     * fingerprint has failed every retry since the screen went away, for want of it.
     */
    fun retryWaiting() = sessions.values.forEach(::retryIfWaiting)

    private fun retryIfWaiting(session: Session) =
        redial(session, startOver = true) { now -> now.takeIf { it.state is SessionState.Waiting } }

    // Synchronized: two threads publishing at once could otherwise store the older snapshot last,
    // bringing back a closed tab or a stale status.
    @Synchronized
    private fun publish() {
        // A copy first: sortedBy throws if the only session is closed while it copies.
        _summaries.value = ArrayList(sessions.values).map { it.now }
            .filter { it.state != SessionState.Closed }.sortedBy { it.id }.map { it.summary() }
    }
}
