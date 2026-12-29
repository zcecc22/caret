package xyz.frentzel.caret.ssh

import com.termux.terminal.TerminalEmulator

private const val RECONNECT_MAX_DELAY_MS = 30_000L
private const val SLOW_AFTER_MS = 10 * 60_000L
private const val SLOW_DELAY_MS = 5 * 60_000L

/** Where a Session is: always exactly one of these, and what is only true there is kept in it. */
internal sealed interface SessionState {
    /** Nothing is dialled until the screen has been measured, as the PTY needs its size. */
    data object Unmeasured : SessionState

    /**
     * [LiveSession.connection] is being made. [retry]: after a drop, so to the user one long wait goes
     * on, and [reason] is why it isn't over; a failure then only ends it if another try is pointless.
     */
    class Dialling(val retry: Boolean, val reason: String? = null) : SessionState

    /** [since] is `elapsedRealtime`. */
    class Connected(val since: Long) : SessionState

    /** Between two tries after a drop. Each wait is its own object, so a timer knows if its wait is over. */
    class Waiting(val reason: String) : SessionState

    /** The Shell ended, as with `exit`. */
    data object Ended : SessionState

    class Failed(val error: String, val localNetworkBlocked: Boolean) : SessionState

    /** The tab is gone, and nothing changes any more. */
    data object Closed : SessionState
}

internal val SessionState.status: SessionStatus
    get() = when (this) {
        SessionState.Unmeasured -> SessionStatus.CONNECTING
        is SessionState.Dialling -> if (retry) SessionStatus.RECONNECTING else SessionStatus.CONNECTING
        is SessionState.Connected -> SessionStatus.CONNECTED
        is SessionState.Waiting -> SessionStatus.RECONNECTING
        SessionState.Ended, SessionState.Closed -> SessionStatus.DISCONNECTED
        is SessionState.Failed -> SessionStatus.FAILED
    }

/** All there is to know about a Session at one moment. Never changed, only replaced: see SessionManager.change. */
internal data class LiveSession(
    val id: Long,
    /** Replaced by a manual retry of a saved server: see SessionManager.reconnectNow. */
    val spec: ConnectionSpec,
    /** Outlive a drop or a failure, so another try forwards them without asking again, and die with the tab. */
    val agentKeys: List<AgentKey>,
    /** The one being made, in use, or last used. Anything another one still reports is out of date. */
    val connection: SshConnection,
    val state: SessionState = SessionState.Unmeasured,
    /** The screen of the connection before, to read until the new one has its own. */
    val lastScreen: TerminalEmulator? = null,
    val size: TerminalSize? = null,
    val backoff: Backoff? = null,
    /** What this connection got; the server is asked again on the next. */
    val agentRefused: Boolean = false,
    /** One notice per Session, however often the server refuses. */
    val refusalNoticed: Boolean = false,
    /** The user refused a request on this connection, and hasn't said whether to stop forwarding. */
    val requestDeclined: Boolean = false,
) {
    val label: String get() = spec.label

    private val forwarding get() = state is SessionState.Connected && agentKeys.isNotEmpty() && !agentRefused

    fun summary() = SessionSummary(
        id = id,
        label = label,
        status = state.status,
        error = when (state) {
            is SessionState.Failed -> state.error
            is SessionState.Waiting -> state.reason
            is SessionState.Dialling -> state.reason
            else -> null
        },
        connection = connection,
        connectedAtElapsedRealtime = (state as? SessionState.Connected)?.since,
        hostId = spec.hostId,
        agentForwarding = forwarding,
        askToStopForwarding = forwarding && requestDeclined,
        trace = if (state is SessionState.Failed) connection.connectTrace else null,
        localNetworkBlocked = state is SessionState.Failed && state.localNetworkBlocked,
        waitingToRetry = state is SessionState.Waiting,
        negotiated = if (state is SessionState.Connected) connection.negotiated else null,
        screen = connection.emulatorOrNull ?: lastScreen,
    )
}

/**
 * How long to wait before the next try: from [initialMs], doubling up to 30 s, and 5 minutes once
 * nothing has lasted for 10 ([startedAt], in `elapsedRealtime`), to spare the battery.
 */
internal data class Backoff(val initialMs: Long, val startedAt: Long, val tries: Int = 0) {
    fun next() = copy(tries = tries + 1)

    fun waitMs(now: Long): Long =
        if (now - startedAt >= SLOW_AFTER_MS) SLOW_DELAY_MS
        else (initialMs shl tries.coerceAtMost(20)).coerceAtMost(RECONNECT_MAX_DELAY_MS)
}
