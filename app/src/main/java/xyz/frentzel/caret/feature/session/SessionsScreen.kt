package xyz.frentzel.caret.feature.session

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LifecycleStartEffect
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.net.rememberLocalNetworkRequest
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.terminal.TerminalViewStates
import xyz.frentzel.caret.terminal.terminalGestures
import xyz.frentzel.caret.ui.design.EmptyState

/**
 * N concurrent sessions, one terminal at a time. Session state lives in [sessionManager], so a
 * rotation can tear this screen down and rebuild it without touching a connection.
 *
 * Switching is by tab. A `HorizontalPager` cannot work: `terminalGestures` claims every touch in
 * the content area on [androidx.compose.ui.input.pointer.PointerEventPass.Initial], so a horizontal
 * swipe there never reaches a pager. Swipe-to-switch would mean reworking that touch ownership on
 * purpose.
 */
@Composable
fun SessionsScreen(
    sessionManager: SessionManager,
    onServers: () -> Unit,
    onReconnect: (sessionId: Long) -> Unit,
    modifier: Modifier = Modifier,
    // SessionSummary carries a hostId, not the host row. A session whose host can't be resolved
    // still renders, falling back to the host portion of its own identity string.
    hosts: List<HostEntity> = emptyList(),
    initialSessionId: Long? = null,
    timesOpened: Int = 0,
    /** The Session on the screen, also after a switch: the one to open on next time. */
    onShown: (Long) -> Unit = {},
    onSignatures: (sessionId: Long, name: String) -> Unit = { _, _ -> },
) {
    val summaries by sessionManager.summaries.collectAsState()
    if (summaries.isEmpty()) {
        // Only shown for the frame before MainActivity pops the terminal off the stack.
        EmptyState(
            message = "No open Sessions.",
            actionLabel = "Open Servers",
            onAction = onServers,
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val activity = LocalActivity.current as ComponentActivity
    val allowLocalNetwork = rememberLocalNetworkRequest(activity)
    val views = remember(activity) { ViewModelProvider(activity)[TerminalViewStates::class.java] }
    LaunchedEffect(summaries) { views.keepOnly(summaries.mapTo(mutableSetOf()) { it.id }) }

    // Falls back to the first session once a target is known to exist, so a freshly-opened screen
    // - or one whose selected session just closed - never shows an empty terminal.
    var requestedId by rememberSaveable { mutableStateOf(initialSessionId) }
    val selectedId = requestedId?.takeIf { id -> summaries.any { it.id == id } }
        ?: summaries.firstOrNull { it.id == initialSessionId }?.id ?: summaries.first().id

    val terminalView = views.of(selectedId)

    // Only the session on screen may write the Clipboard: see SessionManager.shownSessionId.
    LifecycleStartEffect(selectedId) {
        sessionManager.shownSessionId = selectedId
        onStopOrDispose { if (sessionManager.shownSessionId == selectedId) sessionManager.shownSessionId = null }
    }

    LaunchedEffect(selectedId) { onShown(selectedId) }

    fun selectSession(id: Long) {
        requestedId = id
    }

    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    // Open because the shown Session closed or ended, to ask where to go next.
    var choosing by rememberSaveable { mutableStateOf(false) }
    fun choose() {
        choosing = true
        sheetOpen = true
    }
    fun closeSheet() {
        sheetOpen = false
        choosing = false
    }
    val current = summaries.firstOrNull { it.id == selectedId }
    // Before the effect below, which closes the sheet again if another Session was asked for meanwhile.
    // An open sheet is left as it is: its rows must not move under a finger.
    ShellEndEffect(selectedId, current?.status) { if (!sheetOpen) choose() }

    // Keyed on [timesOpened] instead of `Unit`: the terminal is not always torn down between
    // two requests, since `openTerminal` is idempotent when it is already on top, so a session
    // opened while one is showing changes the parameters without recomposing the screen from
    // scratch. With `Unit` that request was silently dropped and the previous session stayed put.
    // Once per request: a rotation runs this again, and must not undo a switch made since.
    // A count, not the id: the user may have switched away from the session asked for again.
    var handled by rememberSaveable { mutableIntStateOf(timesOpened) }
    LaunchedEffect(timesOpened) {
        if (handled == timesOpened) return@LaunchedEffect
        handled = timesOpened
        // What was asked for, as by a notification, must not open under the sheet.
        closeSheet()
        selectSession(
            summaries.firstOrNull { it.id == initialSessionId }?.id ?: selectedId
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        ConnectResultHaptics(selectedId, current?.status)

        val items = summaries.map { summary ->
            val host = hosts.firstOrNull { it.id == summary.hostId }
            SessionItem(
                id = summary.id,
                name = sessionDisplayName(summary.hostId, summary.label, hosts),
                status = summary.status,
                accent = host?.color?.let { Color(it) },
                agentForwarding = summary.agentForwarding,
                connectedAt = summary.connectedAtElapsedRealtime,
                negotiated = summary.negotiated,
            )
        }
        val currentItem = items.first { it.id == selectedId }
        fun close(id: Long) {
            if (id == selectedId) choose()
            sessionManager.closeSession(id)
        }
        val sessionKey: @Composable () -> Unit = {
            SessionKey(current = currentItem, count = items.size, onClick = { sheetOpen = true })
        }
        if (sheetOpen) {
            SessionSheet(
                sessions = items,
                selectedId = selectedId,
                onSelect = ::selectSession,
                onCloseSession = ::close,
                onServers = onServers,
                onStopForwarding = sessionManager::stopForwarding,
                onSignatures = { onSignatures(it.id, it.name) },
                onDismiss = ::closeSheet,
                choosing = choosing,
            )
        }

        // Keyed so nothing remembered below crosses from one session to another. What has to last
        // (scroll position, zoom, selection) is in terminalView.
        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            key(selectedId) {
                SessionTabBody(
                    sessionId = selectedId,
                    sessionManager = sessionManager,
                    view = terminalView,
                    sessionKey = sessionKey,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    current?.takeIf { it.status == SessionStatus.RECONNECTING }?.error?.let { reason ->
                        ReconnectingBar(
                            reason = reason,
                            waiting = current.waitingToRetry,
                            onRetry = { onReconnect(current.id) },
                            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
                        )
                    }
                }
            }
            current?.takeIf { it.status == SessionStatus.FAILED }?.error?.let { error ->
                FailedSessionCard(
                    error = error,
                    trace = current.trace,
                    onRetry = { onReconnect(current.id) },
                    onAllowLocalNetwork = allowLocalNetwork.takeIf { current.localNetworkBlocked },
                    onClose = { close(current.id) },
                    // Above the key row, so the session key stays reachable.
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
        }
    }
}

/**
 * A light Confirm when the shown session finishes connecting and a Reject when it fails: felt
 * without looking up from the keyboard. Only from CONNECTING or RECONNECTING, so opening a session
 * that is already connected stays silent, and only while this screen is shown. The system's touch
 * feedback setting applies (LocalHapticFeedback).
 */
@Composable
private fun ConnectResultHaptics(sessionId: Long?, status: SessionStatus?) {
    val haptics = LocalHapticFeedback.current
    val previous = remember(sessionId) { arrayOfNulls<SessionStatus>(1) }
    LaunchedEffect(sessionId, status) {
        val before = previous[0]
        previous[0] = status
        if (before != SessionStatus.CONNECTING && before != SessionStatus.RECONNECTING) return@LaunchedEffect
        when (status) {
            SessionStatus.CONNECTED -> haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            SessionStatus.FAILED -> haptics.performHapticFeedback(HapticFeedbackType.Reject)
            else -> {}
        }
    }
}

/** Calls [onEnd] when the shown Session's Shell ends (`exit`), never for one that had already ended when shown. */
@Composable
private fun ShellEndEffect(sessionId: Long, status: SessionStatus?, onEnd: () -> Unit) {
    val previous = remember(sessionId) { arrayOfNulls<SessionStatus>(1) }
    LaunchedEffect(sessionId, status) {
        val before = previous[0]
        previous[0] = status
        if (before == SessionStatus.CONNECTED && status == SessionStatus.DISCONNECTED) onEnd()
    }
}
