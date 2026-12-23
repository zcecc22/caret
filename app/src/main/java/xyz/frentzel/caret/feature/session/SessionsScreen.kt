package xyz.frentzel.caret.feature.session

import xyz.frentzel.caret.terminal.SearchHighlight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.clearAndSetSemantics
import xyz.frentzel.caret.ui.design.StatusColors
import xyz.frentzel.caret.ssh.StepState
import xyz.frentzel.caret.ssh.ConnectStep
import xyz.frentzel.caret.ssh.ConnectTrace
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import xyz.frentzel.caret.ui.design.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import xyz.frentzel.caret.core.prefs.SessionLayoutPreferences
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.prefs.BellPreferences
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.ssh.TerminalSize
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.terminal.isPasteLike
import xyz.frentzel.caret.terminal.openableUri
import xyz.frentzel.caret.terminal.DEFAULT_TERMINAL_TEXT_SIZE_SP
import xyz.frentzel.caret.terminal.FONT_SIZE_SP_RANGE
import xyz.frentzel.caret.terminal.TerminalCanvas
import xyz.frentzel.caret.terminal.TerminalFontFamily
import xyz.frentzel.caret.terminal.TerminalInputCapture
import xyz.frentzel.caret.terminal.TerminalLink
import xyz.frentzel.caret.terminal.TerminalMatch
import xyz.frentzel.caret.terminal.TerminalSelectionOverlay
import xyz.frentzel.caret.terminal.collectTerminalRows
import xyz.frentzel.caret.terminal.ctrlChordCode
import xyz.frentzel.caret.terminal.externalRowAt
import xyz.frentzel.caret.terminal.findMatches
import xyz.frentzel.caret.terminal.FloatingKeyboardToggle
import xyz.frentzel.caret.terminal.TerminalSideInset
import xyz.frentzel.caret.terminal.KeyRow
import xyz.frentzel.caret.terminal.hardwareKeyCode
import xyz.frentzel.caret.terminal.shouldHideKeyBar
import xyz.frentzel.caret.terminal.linkAt
import xyz.frentzel.caret.terminal.rememberTerminalSelectionState
import xyz.frentzel.caret.terminal.resolveTerminalTypeface
import xyz.frentzel.caret.terminal.TerminalScheme
import xyz.frentzel.caret.terminal.dragRows
import xyz.frentzel.caret.terminal.arrowFor
import xyz.frentzel.caret.core.prefs.WheelSpeedPreferences
import xyz.frentzel.caret.terminal.terminalGestures
import xyz.frentzel.caret.terminal.wheelButton
import xyz.frentzel.caret.ui.design.EmptyState
import xyz.frentzel.caret.ui.design.MachineText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import androidx.compose.runtime.mutableFloatStateOf
import androidx.core.net.toUri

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
    onNewSession: () -> Unit,
    modifier: Modifier = Modifier,
    // SessionSummary carries a hostId, not the host row. A session whose host can't be resolved
    // still renders, falling back to the host portion of its own identity string.
    hosts: List<HostEntity> = emptyList(),
    initialSessionId: Long? = null,
    /** For a host without its own colour, its group's, as the server tiles show it. */
    groups: List<GroupEntity> = emptyList(),
) {
    val summaries by sessionManager.summaries.collectAsState()
    if (summaries.isEmpty()) {
        // Only shown for the frame before MainActivity pops the terminal off the stack.
        EmptyState(
            message = "No open sessions.",
            actionLabel = "Open Servers",
            onAction = onNewSession,
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    val loggingController = rememberSessionLoggingController()

    // Falls back to the first session once a target is known to exist, so a freshly-opened screen
    // - or one whose selected session just closed - never shows an empty terminal.
    var requestedId by rememberSaveable { mutableStateOf(initialSessionId) }
    val selectedId = requestedId?.takeIf { id -> summaries.any { it.id == id } }
        ?: summaries.firstOrNull { it.id == initialSessionId }?.id ?: summaries.first().id

    // Keyed on the selected session, not shared screen-wide: switching tabs must not leave the
    // bar open over a session that was never searched.
    val searchController = rememberTerminalSearchController(selectedId)

    fun selectSession(id: Long) {
        requestedId = id
    }

    // Keyed on [initialSessionId] instead of `Unit`: the terminal is not always torn down between
    // two requests, since `openTerminal` is idempotent when it is already on top, so a session
    // opened while one is showing changes this parameter without recomposing the screen from
    // scratch. With `Unit` that request was silently dropped and the previous session stayed put.
    LaunchedEffect(initialSessionId) {
        selectSession(
            summaries.firstOrNull { it.id == initialSessionId }?.id ?: selectedId
        )
    }

    val bellContext = LocalContext.current
    val bellMode by rememberPrefState { BellPreferences.get(it) }

    Column(modifier = modifier.fillMaxSize()) {
        val current = summaries.firstOrNull { it.id == selectedId }
        ConnectResultHaptics(selectedId, current?.status)

        // current.connection, not a CONNECTED-gated one: "Stop logging" must stay reachable through a
        // drop or reconnect. Memoized per connection, which a reconnect replaces.
        val loggingFlow = remember(current?.connection) {
            current?.connection?.isLogging ?: MutableStateFlow(false)
        }
        val isLogging by loggingFlow.collectAsState()
        val items = summaries.map { summary ->
            val host = hosts.firstOrNull { it.id == summary.hostId }
            SessionItem(
                id = summary.id,
                name = sessionDisplayName(summary.hostId, summary.label, hosts),
                status = summary.status,
                accent = (host?.color ?: groups.firstOrNull { it.id == host?.groupId }?.color)?.let { Color(it) },
                agentForwarding = summary.agentForwarding,
                connectedAt = summary.connectedAtElapsedRealtime,
                negotiated = summary.negotiated,
            )
        }
        val currentItem = items.first { it.id == selectedId }
        var sheetOpen by rememberSaveable { mutableStateOf(false) }
        val pill: @Composable () -> Unit = {
            SessionPill(current = currentItem, count = items.size, onClick = { sheetOpen = true })
        }
        if (sheetOpen) {
            SessionSheet(
                sessions = items,
                selectedId = selectedId,
                onSelect = ::selectSession,
                onCloseSession = sessionManager::closeSession,
                onNewSession = onNewSession,
                onSearch = searchController::show,
                bellMode = bellMode,
                onBellMode = { mode -> BellPreferences.set(bellContext, mode) },
                isLogging = isLogging,
                canLog = current?.status == SessionStatus.CONNECTED && current.connection != null,
                onStartLogging = { current?.connection?.let(loggingController::requestStart) },
                onStopLogging = { current?.connection?.stopLogging() },
                onDismiss = { sheetOpen = false },
            )
        }

        // Keyed so each session gets its own emulator, scroll position, selection, latches and zoom.
        // Unkeyed, switching from a connected tab to a FAILED or reconnecting one kept showing the
        // previous session's screen, because the emulator is only reassigned on CONNECTED/CONNECTING.
        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            key(selectedId) {
                SessionTabBody(
                    sessionId = selectedId,
                    sessionManager = sessionManager,
                    searchController = searchController,
                    pill = pill,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            current?.takeIf { it.status == SessionStatus.FAILED }?.error?.let { error ->
                FailedSessionCard(
                    error = error,
                    trace = current.trace,
                    onRetry = { sessionManager.reconnectNow(current.id) },
                    onClose = { sessionManager.closeSession(current.id) },
                    // Above the key row, so the pill and keyboard stay reachable.
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                )
            }
        }
    }

    SessionLoggingEffects(loggingController)
}

/**
 * One session's terminal and key bar. Reads live state from [sessionManager]; owns nothing that
 * would need saving across rotation.
 */
// WindowInsets.isImeVisible is @ExperimentalLayoutApi - the key bar's keyboard button needs to know
// whether the IME is up to decide between showing and hiding it, and there is no stable equivalent.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SessionTabBody(
    sessionId: Long,
    sessionManager: SessionManager,
    searchController: TerminalSearchController,
    modifier: Modifier = Modifier,
    pill: @Composable () -> Unit = {},
) {
    val summaries by sessionManager.summaries.collectAsState()
    val summary = summaries.firstOrNull { it.id == sessionId } ?: return
    val focusRequester = remember { FocusRequester() }

    // The keyboard button's two halves live here, not in KeyRow, because this is what owns the
    // focus: TerminalInputCapture's shim is the only focusable thing on the screen, and an IME with
    // nothing focused has nowhere to send what it types. Showing the keyboard is focus then show,
    // in that order - requestFocus() on an already-focused field is a no-op, which is why the
    // button cannot be that call alone.
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible

    // Unlike cursor style and scrollback - baked into the connection at connect() time - font and
    // line height touch only this composable's renderer, so they apply live with no reconnect.
    val profileOrDefault by rememberPrefState { TerminalProfilePreferences.get(it) }
    // Only the selection tint is read here; every other colour comes from emulator.mColors.
    val selectionColor = TerminalScheme.selectionHighlight
    val fontFamily = TerminalFontFamily.fromStored(profileOrDefault.fontFamily)

    val fontContext = LocalContext.current
    val terminalTypeface =
        remember(fontFamily, profileOrDefault.customFontUri) {
            resolveTerminalTypeface(fontContext, fontFamily, profileOrDefault.customFontUri)
        }
    val lineHeightMultiplier = profileOrDefault.lineHeightMultiplier

    var terminalEmulator by remember { mutableStateOf<TerminalEmulator?>(null) }
    var measuredSize by remember { mutableStateOf<TerminalSize?>(null) }
    var ctrlLatched by remember { mutableStateOf(false) }
    var altLatched by remember { mutableStateOf(false) }
    val hideKeyBarPref by rememberPrefState { SessionLayoutPreferences.getHideKeyBarWithKeyboard(it) }
    val configuration = LocalConfiguration.current
    val keyBarHidden = shouldHideKeyBar(
        hideKeyBarPref,
        configuration.keyboard,
        configuration.hardKeyboardHidden,
        rememberKeyboardDevices(),
    )
    LaunchedEffect(keyBarHidden) {
        if (keyBarHidden) {
            ctrlLatched = false
            altLatched = false
        }
    }

    // topRow <= 0 is how far into the scrollback the view is; scrollDragRemainderPx carries a
    // drag's sub-cell remainder between events, so slow swipes accumulate to a full row instead of
    // rounding to zero every frame.
    var topRow by remember { mutableIntStateOf(0) }
    var scrollDragRemainderPx by remember { mutableFloatStateOf(0f) }
    val wheelSpeed by rememberPrefState { WheelSpeedPreferences.get(it) }

    var searchQuery by remember(sessionId) { mutableStateOf("") }
    var searchMatches by remember(sessionId) { mutableStateOf(emptyList<TerminalMatch>()) }
    var searchMatchIndex by remember(sessionId) { mutableIntStateOf(0) }

    fun jumpToSearchMatch(index: Int) {
        val matches = searchMatches
        val emulator = terminalEmulator
        if (matches.isEmpty() || emulator == null) return
        val clamped = ((index % matches.size) + matches.size) % matches.size
        searchMatchIndex = clamped
        val maxScrollback = emulator.screen.activeTranscriptRows
        topRow = externalRowAt(emulator, matches[clamped].row).coerceIn(-maxScrollback, 0)
    }

    // What the canvas paints for the open search: every hit, the current one in the accent. Mapped to
    // external rows here, where the emulator is, and redrawn with each frame like the text.
    val searchHighlights = run {
        val emulator = terminalEmulator
        if (!searchController.open || emulator == null || searchMatches.isEmpty()) {
            emptyList()
        } else {
            searchMatches.mapIndexed { i, m ->
                SearchHighlight(
                    externalRowAt(emulator, m.row),
                    m.col,
                    m.length,
                    if (i == searchMatchIndex) TerminalScheme.searchCurrent else TerminalScheme.searchMatch,
                )
            }
        }
    }

    var fontSizeSp by remember { mutableStateOf(DEFAULT_TERMINAL_TEXT_SIZE_SP) }
    // Keyed on the row's id alone, so a later settings edit doesn't stomp an in-progress
    // pinch-to-resize.
    LaunchedEffect(profileOrDefault.fontSizeSp) { fontSizeSp = profileOrDefault.fontSizeSp.sp }

    // Coordinates are the external row system, same as topRow.
    val selectionState = rememberTerminalSelectionState()

    var detectedLink by remember { mutableStateOf<TerminalLink?>(null) }

    val redrawRequests = remember { Channel<Unit>(Channel.CONFLATED) }
    val frame = remember { mutableIntStateOf(0) }

    // A fresh query or opening the bar jumps to the first match - the one case where scrolling
    // the view is wanted.
    LaunchedEffect(searchController.open, searchQuery) {
        val emulator = terminalEmulator
        val matches =
            if (searchController.open && emulator != null && searchQuery.isNotEmpty()) {
                findMatches(collectTerminalRows(emulator), searchQuery)
            } else {
                emptyList()
            }
        searchMatches = matches
        if (matches.isNotEmpty()) jumpToSearchMatch(0) else searchMatchIndex = 0
    }

    // Live output re-runs the search sampled - not debounced, for the same reason screenText
    // below is: a build log with no pause would never let debounce emit. Only refreshes the
    // match list, never touches topRow, or output the user isn't scrolled back to look at would
    // keep yanking the view to a stale match. collectTerminalRows touches the emulator and must
    // stay on Main (see SshConnection's threading note); only the string search itself moves off
    // it.
    LaunchedEffect(sessionId) {
        snapshotFlow { frame.intValue }.sample(300).collect {
            if (!searchController.open || searchQuery.isEmpty()) return@collect
            val emulator = terminalEmulator ?: return@collect
            val rows = collectTerminalRows(emulator)
            val matches = withContext(Dispatchers.Default) { findMatches(rows, searchQuery) }
            searchMatches = matches
            searchMatchIndex = searchMatchIndex.coerceIn(0, (matches.size - 1).coerceAtLeast(0))
        }
    }

    LaunchedEffect(Unit) {
        for (unused in redrawRequests) {
            withFrameNanos { }
            frame.intValue++
        }
    }

    // Rate-limited to one announcement per 400ms so a screen reader isn't flooded per tick - sample
    // over debounce because a build log with no pause would otherwise never let debounce emit.
    var screenText by remember { mutableStateOf("") }
    LaunchedEffect(summary.connection) {
        summary.connection.outputTick.sample(400).collect {
            val emulator = terminalEmulator
            screenText =
                emulator?.screen?.getSelectedText(0, 0, emulator.mColumns, emulator.mRows)
                    ?.trimEnd() ?: ""
        }
    }

    // Re-runs on a fresh SshConnection identity: first connect, or a reconnect.
    LaunchedEffect(summary.connection) {
        summary.connection.outputTick.collect {
            redrawRequests.trySend(Unit)
            // New output while scrolled back must not yank the view to the bottom, nor silently
            // show stale content. When the live screen scrolls, row 0 in the external coordinate
            // system moves with it, so a fixed topRow would drift to point at different history
            // than the user was looking at. getScrollCounter() is that delta since it was last
            // cleared; shift topRow by it, then always clear it so it carries nothing into the next
            // scroll.
            val emulator = terminalEmulator
            if (emulator != null) {
                val scrolled = emulator.scrollCounter
                if (scrolled != 0) {
                    if (topRow < 0) {
                        topRow =
                            (topRow - scrolled).coerceIn(-emulator.screen.activeTranscriptRows, 0)
                    }
                    // The selection points into the same buffer rows - shift it the same way, or it
                    // grabs different text than what's highlighted once the screen scrolls.
                    selectionState.shiftForScroll(scrolled)
                }
                emulator.clearScrollCounter()
            }
        }
    }

    LaunchedEffect(summary.connection, summary.status) {
        if (summary.status == SessionStatus.CONNECTED) {
            terminalEmulator = summary.connection.emulatorOrNull
            redrawRequests.trySend(Unit)
        } else if (summary.status == SessionStatus.CONNECTING) {
            // Fresh connection and emulator: drop the old buffer and anything pointing into it.
            terminalEmulator = null
            topRow = 0
            selectionState.clear()
        }
    }

    // TerminalEmulator has no internal blink timer, only the boolean, so this loop is the schedule.
    // setCursorBlinkingEnabled is re-applied live rather than trusting what connect() baked in, so
    // toggling the setting reaches an open session - unlike cursor style and scrollback depth,
    // which the engine reads only at connection time.
    LaunchedEffect(terminalEmulator, profileOrDefault.cursorBlink) {
        val emulator = terminalEmulator ?: return@LaunchedEffect
        emulator.setCursorBlinkingEnabled(profileOrDefault.cursorBlink)
        if (!profileOrDefault.cursorBlink) return@LaunchedEffect
        var visible = true
        while (isActive) {
            delay(530)
            visible = !visible
            emulator.setCursorBlinkState(visible)
            redrawRequests.trySend(Unit)
        }
    }

    // beginConnectIfNeeded no-ops after the first call, so recomposition calling it again is fine.
    LaunchedEffect(sessionId) {
        val first = snapshotFlow { measuredSize }.filterNotNull().first()
        sessionManager.beginConnectIfNeeded(
            sessionId,
            first.cols,
            first.rows,
            first.cellWidthPx,
            first.cellHeightPx
        )
    }

    LaunchedEffect(summary.connection) {
        snapshotFlow { measuredSize }.filterNotNull().debounce(150).collect { size ->
            summary.connection.resize(size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
            sessionManager.updateSize(
                sessionId,
                size.cols,
                size.rows,
                size.cellWidthPx,
                size.cellHeightPx
            )
        }
    }

    fun sendText(text: String) {
        // The keyboard's own paste arrives here as typed text; it gets the same treatment as the
        // PASTE key: bracketed, with ESC and C1 stripped. A pending latch is spent on it, not applied.
        val emulator = summary.connection.emulatorOrNull
        if (emulator != null && isPasteLike(text)) {
            ctrlLatched = false
            altLatched = false
            emulator.paste(text)
            return
        }
        // The latch is a one-shot modifier for the next keypress, not the next batch: a fast burst
        // can coalesce several characters into one delta, and only the first of those was actually
        // typed while the modifier was held.
        val toSend =
            if (text.isNotEmpty() && (ctrlLatched || altLatched)) {
                applyLatchedModifiers(text, ctrl = ctrlLatched, alt = altLatched)
                    .also { ctrlLatched = false; altLatched = false }
            } else {
                text
            }.replace('\n', '\r')
        summary.connection.write(toSend)
    }

    fun sendSpecialKey(keyCode: Int, extraModifiers: Int = 0) {
        val emulator = summary.connection.emulatorOrNull
        val keyMode = extraModifiers or
            (if (ctrlLatched) KeyHandler.KEYMOD_CTRL else 0) or (if (altLatched) KeyHandler.KEYMOD_ALT else 0)
        ctrlLatched = false
        altLatched = false
        val code =
            KeyHandler.getCode(
                keyCode,
                keyMode,
                emulator?.isCursorKeysApplicationMode ?: false,
                emulator?.isKeypadApplicationMode ?: false,
            )
        if (code != null) summary.connection.write(code)
    }

    // TerminalEmulator.sendMouseEvent picks SGR 1006 vs. legacy X10 internally from DECSET state;
    // this only converts a pixel offset to the 1-based column and row it expects.
    fun mouseCell(offset: Offset): Pair<Int, Int>? {
        val size = measuredSize ?: return null
        return (offset.x / size.cellWidthPx).toInt() + 1 to (offset.y / size.cellHeightPx).toInt() + 1
    }

    fun sendMouseClick(offset: Offset) {
        val emulator = terminalEmulator ?: return
        val (column, row) = mouseCell(offset) ?: return
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, column, row, true)
        emulator.sendMouseEvent(TerminalEmulator.MOUSE_LEFT_BUTTON, column, row, false)
    }

    // One wheel step per `rowsPerStep` rows of finger travel: tmux moves 5 lines a step, so at a
    // step per row the text ran five times ahead of the finger.
    fun sendMouseWheel(offset: Offset, dy: Float) {
        val emulator = terminalEmulator ?: return
        val cellHeightPx = measuredSize?.cellHeightPx ?: return
        val (column, row) = mouseCell(offset) ?: return
        val (notches, remainder) = dragRows(scrollDragRemainderPx + dy, cellHeightPx * wheelSpeed.rowsPerStep)
        scrollDragRemainderPx = remainder
        repeat(abs(notches)) { emulator.sendMouseEvent(wheelButton(notches), column, row, true) }
    }

    val localContext = LocalContext.current

    fun shareSelection(text: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(
            Intent.EXTRA_TEXT,
            text
        )
        }
        localContext.startActivity(Intent.createChooser(send, null))
    }

    // See openableUri for which links may be opened at all, and why only http(s).
    fun openLink(link: TerminalLink) {
        val uri = link.openableUri()?.toUri() ?: return
        runCatching {
            localContext.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE),
            )
        }
    }

    val toggleKeyboard: () -> Unit = {
        if (imeVisible) {
            keyboardController?.hide()
        } else {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    // imePadding lives on KeyRow or its stand-in below, not on this Column - see that call site.
    Column(modifier = modifier) {
        if (searchController.open) {
            TerminalSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                matchCount = searchMatches.size,
                matchIndex = searchMatchIndex,
                onNext = { jumpToSearchMatch(searchMatchIndex + 1) },
                onPrevious = { jumpToSearchMatch(searchMatchIndex - 1) },
                onClose = { searchController.hide() },
            )
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxSize()
                .background(TerminalScheme.backgroundColor)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // With the Key Row hidden, the pill and keyboard toggle float in a strip of
                    // their own below the grid: over it, they hid the bottom rows (a full
                    // screen's prompt, a long command typed at the right).
                    .padding(bottom = if (keyBarHidden) FloatingStripHeight else 0.dp)
                    .background(TerminalScheme.backgroundColor)
                    // Before the gestures, so touch offsets are measured from the grid's own edge.
                    .padding(horizontal = TerminalSideInset)
                    // Preview rather than onKeyEvent: claims the event before
                    // TerminalInputCapture's BasicTextField, so Ctrl+C isn't first eaten by the
                    // field's own copy shortcut.
                    .onPreviewKeyEvent { event ->
                        val emulator = terminalEmulator
                        val bytes =
                            hardwareKeyCode(
                                event = event,
                                cursorApp = emulator?.isCursorKeysApplicationMode ?: false,
                                keypadApp = emulator?.isKeypadApplicationMode ?: false,
                            )
                        if (bytes != null) {
                            summary.connection.write(bytes)
                            true
                        } else {
                            false
                        }
                    }
                    .terminalGestures(
                        onScrollStart = { scrollDragRemainderPx = 0f },
                        onDrag = { dy ->
                            val cellHeightPx = measuredSize?.cellHeightPx ?: return@terminalGestures
                            val emulator = terminalEmulator
                            val (rows, remainder) = dragRows(scrollDragRemainderPx + dy, cellHeightPx)
                            scrollDragRemainderPx = remainder
                            if (rows != 0 && emulator?.isAlternateBufferActive == true) {
                                // The alternate screen (less, man, vim, tmux without mouse) has no
                                // scrollback to show: send ↑ or ↓ a row at a time instead, as
                                // other terminals do, in the app's own cursor-key mode.
                                repeat(abs(rows)) { sendSpecialKey(arrowFor(rows)) }
                            } else if (rows != 0) {
                                val maxScrollback = emulator?.screen?.activeTranscriptRows ?: 0
                                topRow = (topRow - rows).coerceIn(-maxScrollback, 0)
                            }
                        },
                        onPinch = { scale ->
                            fontSizeSp = (fontSizeSp.value * scale).coerceIn(
                                FONT_SIZE_SP_RANGE.start,
                                FONT_SIZE_SP_RANGE.endInclusive
                            ).sp
                        },
                        onTap = { offset ->
                            val emulator = terminalEmulator
                            val size = measuredSize
                            val link =
                                if (emulator != null && size != null) {
                                    val col = (offset.x / size.cellWidthPx).toInt()
                                        .coerceIn(0, emulator.mColumns - 1)
                                    val screenRow = (offset.y / size.cellHeightPx).toInt()
                                        .coerceIn(0, emulator.mRows - 1)
                                    linkAt(emulator, screenRow + topRow, col)
                                } else {
                                    null
                                }
                            if (link != null) {
                                detectedLink = link
                            } else {
                                focusRequester.requestFocus()
                                selectionState.clear() // tapping outside a selection dismisses it, same as Android's own text selection
                            }
                        },
                        onLongPress = { offset ->
                            val emulator = terminalEmulator
                            val size = measuredSize
                            if (emulator != null && size != null) {
                                selectionState.selectWord(
                                    emulator,
                                    size.cellWidthPx,
                                    size.cellHeightPx,
                                    topRow,
                                    offset
                                )
                            }
                        },
                        isMouseReportingActive = {
                            terminalEmulator?.isMouseTrackingActive() ?: false
                        },
                        onMouseClick = ::sendMouseClick,
                        onMouseWheel = ::sendMouseWheel,
                    ),
            ) {
                TerminalCanvas(
                    emulator = terminalEmulator,
                    frame = frame,
                    onMeasured = { cols, rows, cellW, cellH ->
                        measuredSize = TerminalSize(cols, rows, cellW, cellH)
                    },
                    modifier = Modifier.matchParentSize(),
                    fontSizeSp = fontSizeSp,
                    typeface = terminalTypeface,
                    lineHeightMultiplier = lineHeightMultiplier,
                    topRow = topRow,
                    selection = selectionState.selection,
                    selectionColor = selectionColor,
                    searchHighlights = searchHighlights,
                )
                TerminalInputCapture(
                    focusRequester = focusRequester,
                    resetKey = sessionId,
                    // Lambdas, not ::sendText: the Compose compiler memoises a local function
                    // reference without keying on what it captures, so ::sendText kept writing to
                    // the previous tab's summary. Any local fun that reads summary must be passed
                    // as a lambda.
                    onText = { sendText(it) },
                    onBackspace = { n ->
                        summary.connection.write("\u007F".repeat(n))
                    },
                    // See TerminalInputCapture for why the field carries this instead of the canvas.
                    // Named per session with the label the chip rail shows, so announcement and screen
                    // agree.
                    accessibilityLabel = "Terminal, ${summary.label}",
                    screenText = screenText,
                    modifier = Modifier.matchParentSize(),
                )
                TerminalSelectionOverlay(
                    state = selectionState,
                    emulator = terminalEmulator,
                    cellWidthPx = measuredSize?.cellWidthPx ?: 0,
                    cellHeightPx = measuredSize?.cellHeightPx ?: 0,
                    topRow = topRow,
                    onCopy = { text -> summary.connection.onCopyTextToClipboard(text) },
                    onPaste = { summary.connection.onPasteTextFromClipboard() },
                    onShare = ::shareSelection,
                )
                detectedLink?.let { link ->
                    LinkActionDialog(
                        link = link,
                        onOpen = { openLink(link); detectedLink = null },
                        onCopy = {
                            summary.connection.onCopyTextToClipboard(link.text); detectedLink = null
                        },
                        onDismiss = { detectedLink = null },
                    )
                }
            }
            // A sibling of the gesture-bearing Box, not a descendant of it - terminalGestures
            // consumes every down on the Initial pass, which would otherwise swallow the tap.
            if (topRow < 0) {
                JumpToBottomBadge(
                    linesBack = -topRow,
                    onClick = { topRow = 0 },
                    modifier = Modifier
                        // Hidden Key Row: at the strip's start, clear of the pill at its end.
                        .align(if (keyBarHidden) Alignment.BottomStart else Alignment.BottomEnd)
                        .padding(12.dp),
                )
            }
            if (keyBarHidden) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 12.dp, vertical = FloatingStripPadding)
                        .height(48.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    pill()
                    FloatingKeyboardToggle(visible = imeVisible, onClick = toggleKeyboard)
                }
            }
        }
        // `imePadding()` belongs here, on the key bar or its stand-in, never on the outer Column. With it on
        // the Column - whose other child is a `weight(1f)` Box - each frame of the IME-hide
        // animation recomputes the remaining-space split from a bottom padding that is itself still
        // animating. If one frame's inset makes the padding read larger than the Column's height,
        // `weight(1f)` clamps the terminal to zero for that frame and the key bar is placed
        // immediately after it, at the top, which reads as a second key bar flashing. Padding only
        // this one removes the weighted sibling from the equation.
        if (keyBarHidden) {
            Spacer(modifier = Modifier.imePadding())
        } else KeyRow(
            ctrlLatched = ctrlLatched,
            altLatched = altLatched,
            onCtrlToggle = { ctrlLatched = !ctrlLatched },
            onAltToggle = { altLatched = !altLatched },
            onSpecialKey = { keyCode, extraModifiers -> sendSpecialKey(keyCode, extraModifiers) },
            onPaste = { summary.connection.onPasteTextFromClipboard() },
            keyboardVisible = imeVisible,
            onKeyboardToggle = toggleKeyboard,
            modifier = Modifier.imePadding(),
            leading = pill,
            // Connecting, failed or ended: nothing would receive the keys.
            keysEnabled = summary.status == SessionStatus.CONNECTED,
        )
    }

    // The keyboard waits for the session. Up while connecting, it covered the progress and the
    // failure card behind it, and Android could bring it back from the last run. So: down on
    // arrival unless connected, and up once when this session first connects. A drop later leaves
    // it alone, and so does the user showing it themselves while connecting.
    val connected = summary.status == SessionStatus.CONNECTED
    var keyboardRaisedFor by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(sessionId, connected) {
        if (connected) {
            focusRequester.requestFocus()
            if (keyboardRaisedFor != sessionId) {
                keyboardRaisedFor = sessionId
                keyboardController?.show()
            }
        } else if (keyboardRaisedFor != sessionId) {
            keyboardController?.hide()
        }
    }
}

/**
 * A failed connection says what happened and what to do next, in the middle of the terminal rather
 * than as a red line over an empty screen: Retry as the main action, Close as the way out.
 */
@Composable
internal fun FailedSessionCard(
    error: String,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    trace: ConnectTrace? = null,
) {
    Surface(
        modifier = modifier.widthIn(max = 420.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Couldn't connect", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            if (trace?.target != null) ConnectChecklist(trace, error) else Text(error, style = MaterialTheme.typography.bodyMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose) { Text("Close session") }
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

/**
 * Where the connection got to: every step of the target, done, failed or not reached, with [error]
 * under the one that failed. A jump host is one line unless it is the hop that failed.
 */
@Composable
private fun ConnectChecklist(trace: ConnectTrace, error: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (hop in trace.hops) {
            if (hop.isTarget) {
                for ((step, state) in hop.steps) {
                    StepRow(state, step.label(), detail = if (step == ConnectStep.REACH) hop.hostPort else null)
                    if (state == StepState.FAILED) FailureReason(error)
                }
            } else if (hop.failed) {
                StepRow(StepState.FAILED, "Jump Host", detail = hop.hostPort)
                for ((step, state) in hop.steps) {
                    StepRow(state, step.label(), indent = true)
                    if (state == StepState.FAILED) FailureReason(error, indent = true)
                }
            } else {
                val state = if (hop.steps.values.all { it == StepState.DONE }) StepState.DONE else StepState.NOT_REACHED
                StepRow(state, "Jump Host", detail = hop.hostPort)
            }
        }
    }
}

private fun ConnectStep.label(): String = when (this) {
    ConnectStep.REACH -> "Reach server"
    ConnectStep.SECURE_CHANNEL -> "Secure channel"
    ConnectStep.HOST_KEY -> "Host Key"
    ConnectStep.SIGN_IN -> "Sign in"
    ConnectStep.SHELL -> "Open Shell"
}

@Composable
private fun StepRow(state: StepState, label: String, detail: String? = null, indent: Boolean = false) {
    val (glyph, color, spoken) = when (state) {
        StepState.DONE -> Triple("✓", StatusColors.ok(), "done")
        StepState.FAILED -> Triple("✗", MaterialTheme.colorScheme.error, "failed")
        StepState.NOT_REACHED -> Triple("○", MaterialTheme.colorScheme.onSurfaceVariant, "not reached")
    }
    Row(
        modifier = Modifier
            .padding(start = if (indent) 20.dp else 0.dp)
            .clearAndSetSemantics { contentDescription = listOfNotNull(label, detail, spoken).joinToString(", ") },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MachineText(glyph, color = color, style = MaterialTheme.typography.bodyMedium)
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state == StepState.NOT_REACHED) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        )
        if (detail != null) {
            MachineText(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FailureReason(error: String, indent: Boolean = false) {
    Text(
        error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = if (indent) 44.dp else 24.dp, bottom = 2.dp),
    )
}

/** Scrollback position and jump-to-bottom in one: shown only while scrolled back. */
@Composable
private fun JumpToBottomBadge(linesBack: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        // TalkBack reads the bare glyph as "50 down arrow", which doesn't say what the tap does.
        modifier = modifier.semantics {
            contentDescription = "Scrolled back $linesBack lines. Jump to bottom."
        },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 4.dp,
    ) {
        MachineText(
            "$linesBack ↓",
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelLarge
        )
    }
}

/** The strip under the grid that holds the floating pill and keyboard toggle (48dp) with the Key Row hidden. */
internal val FloatingStripPadding = 6.dp
internal val FloatingStripHeight = 48.dp + FloatingStripPadding * 2

/** "Open" is offered only for an http(s) link or an IP (see [openableUri]); anything else is copy-only. */
@Composable
private fun LinkActionDialog(
    link: TerminalLink,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(link.text) },
        text = { Text(if (link.openableUri() != null) "Open in browser or copy?" else "Copy this text?") },
        confirmButton = { TextButton(onClick = onCopy) { Text("Copy") } },
        dismissButton = {
            Row {
                if (link.openableUri() != null) TextButton(onClick = onOpen) { Text("Open") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * The key row's one-shot CTRL/ALT applied to the first typed character, both at once when both are
 * latched: CTRL maps it through the same table as a hardware Ctrl chord (letters, plus `[`, space,
 * `\`, ...), ALT prefixes ESC. Only the first code point is modified; the rest of a coalesced burst
 * was typed after the modifier was used.
 */
internal fun applyLatchedModifiers(text: String, ctrl: Boolean, alt: Boolean): String {
    if (text.isEmpty()) return text
    val first = text.codePointAt(0)
    val firstLength = Character.charCount(first)
    var head = text.substring(0, firstLength)
    if (ctrl) ctrlChordCode(first)?.let { head = it.toString() }
    if (alt) head = "\u001B$head"
    return head + text.substring(firstLength)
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
