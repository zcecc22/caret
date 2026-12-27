package xyz.frentzel.caret.feature.session

import android.content.Intent
import android.view.KeyEvent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import kotlin.math.abs
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.terminal.CURSOR_BLINK_MS
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.ssh.TerminalSize
import xyz.frentzel.caret.terminal.CellMetrics
import xyz.frentzel.caret.terminal.KeyRow
import xyz.frentzel.caret.terminal.TerminalCanvas
import xyz.frentzel.caret.terminal.TerminalFontFamily
import xyz.frentzel.caret.terminal.TerminalGrid
import xyz.frentzel.caret.terminal.TerminalInputCapture
import xyz.frentzel.caret.terminal.TerminalLink
import xyz.frentzel.caret.terminal.TerminalScheme
import xyz.frentzel.caret.terminal.TerminalSelectionOverlay
import xyz.frentzel.caret.terminal.TerminalSideInset
import xyz.frentzel.caret.terminal.TerminalViewState
import xyz.frentzel.caret.terminal.arrowFor
import xyz.frentzel.caret.terminal.copyToClipboard
import xyz.frentzel.caret.terminal.ctrlChordCode
import xyz.frentzel.caret.terminal.dragRows
import xyz.frentzel.caret.terminal.hardwareKeyCode
import xyz.frentzel.caret.terminal.isPasteLike
import xyz.frentzel.caret.terminal.linkAt
import xyz.frentzel.caret.terminal.openableUri
import xyz.frentzel.caret.terminal.resolveTerminalTypeface
import xyz.frentzel.caret.terminal.terminalGestures
import xyz.frentzel.caret.terminal.wheelButton
import xyz.frentzel.caret.ui.design.MachineText

/**
 * One session's terminal and key row. Reads live state from [sessionManager], and keeps what the user
 * did to the view in [view], which outlives this composable.
 */
// FlowPreview: sample and debounce.
@OptIn(FlowPreview::class)
@Composable
internal fun SessionTabBody(
    sessionId: Long,
    sessionManager: SessionManager,
    view: TerminalViewState,
    modifier: Modifier = Modifier,
    sessionKey: @Composable () -> Unit = {},
    /** Over the top of the terminal, below the search bar. */
    notice: @Composable BoxScope.() -> Unit = {},
) {
    val summaries by sessionManager.summaries.collectAsState()
    val summary = summaries.firstOrNull { it.id == sessionId } ?: return
    val connection = summary.connection
    val search = view.search
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }

    val keyboardController = LocalSoftwareKeyboardController.current

    // A tap on the terminal is the way back to a dismissed keyboard. Focus then show, in that order:
    // TerminalInputCapture's shim stays focused for the whole session, so requestFocus() alone does
    // nothing once the keyboard has been dismissed, and an IME with nothing focused has nowhere to type.
    fun showKeyboard() {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    // The Font touches only this composable's renderer, so it applies live with no reconnect.
    val profile by rememberPrefState { TerminalProfilePreferences.get(it) }
    val fontFamily = TerminalFontFamily.fromStored(profile.fontFamily)
    val typeface = remember(fontFamily, profile.customFontUri) {
        resolveTerminalTypeface(context, fontFamily, profile.customFontUri)
    }
    LaunchedEffect(view, profile.fontSizeSp) { view.useFontSizeSetting(profile.fontSizeSp) }

    var grid by remember { mutableStateOf<TerminalGrid?>(null) }
    var cells by remember { mutableStateOf<CellMetrics?>(null) }
    val measuredSize = remember(grid, cells) {
        grid?.let { g -> cells?.let { c -> TerminalSize(g.columns, g.rows, c.widthPx, c.height) } }
    }

    var detectedLink by remember { mutableStateOf<TerminalLink?>(null) }
    val redrawRequests = remember { Channel<Unit>(Channel.CONFLATED) }
    val frame = remember { mutableIntStateOf(0) }
    val typed = remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        for (unused in redrawRequests) {
            withFrameNanos { }
            frame.intValue++
        }
    }

    // While a drop is being repaired this is the old connection's screen, so it can still be read:
    // see SessionSummary.screen.
    LaunchedEffect(summary.screen) {
        view.show(summary.screen)
        redrawRequests.trySend(Unit)
    }

    // Re-runs on a fresh SshConnection identity: first connect, or a reconnect.
    LaunchedEffect(connection) {
        connection.outputTick.collect {
            view.followOutput()
            redrawRequests.trySend(Unit)
        }
    }

    fun jumpToMatch(index: Int) {
        val matches = search.matches
        if (matches.isEmpty()) return
        search.index = index.mod(matches.size)
        view.scrollTo(matches[search.index])
    }

    // A fresh query, or opening the bar, jumps to the first match - the one case where scrolling the
    // view is wanted. Not before typing pauses: each letter would search the whole Scrollback.
    LaunchedEffect(search.open, search.query) {
        if (search.open && search.query.isNotEmpty()) delay(SEARCH_TYPING_PAUSE_MS)
        search.refresh(view)
        if (search.open && search.landedOn != search.query) {
            search.landedOn = search.query
            jumpToMatch(0)
        }
    }

    // Live output re-runs the search sampled - not debounced: a build log with no pause would never
    // let debounce emit. Only refreshes the match list, never the scroll position, or output the
    // user isn't scrolled back to look at would keep yanking the view to a stale match.
    LaunchedEffect(view) {
        snapshotFlow { frame.intValue to grid }.sample(SEARCH_REFRESH_MS).collect {
            if (search.open && search.query.isNotEmpty()) search.refresh(view)
        }
    }

    // The screen as text, for a screen reader; building it twice a second for nobody costs battery.
    // Rate-limited so the reader isn't flooded per tick, by sample for the same reason as above.
    val accessibilityOn = rememberAccessibilityOn()
    var screenText by remember { mutableStateOf("") }
    LaunchedEffect(view, accessibilityOn) {
        if (!accessibilityOn) {
            screenText = ""
            return@LaunchedEffect
        }
        snapshotFlow { frame.intValue }.sample(SCREEN_TEXT_MS).collect {
            screenText = view.emulator
                ?.let { it.screen.getSelectedText(0, 0, it.mColumns, it.mRows).trimEnd() }
                .orEmpty()
        }
    }

    // The engine has no blink timer, only the state, so this loop is the schedule. It runs only for
    // a connected session on screen; otherwise the cursor stays put. Typing restarts it, so the
    // cursor is visible while it moves.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(view.emulator, summary.status, typed.intValue, lifecycleOwner) {
        val emulator = view.emulator ?: return@LaunchedEffect
        emulator.setCursorBlinkState(true)
        redrawRequests.trySend(Unit)
        if (summary.status != SessionStatus.CONNECTED) return@LaunchedEffect
        lifecycleOwner.lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { onScreen ->
            var visible = true
            while (onScreen) {
                delay(CURSOR_BLINK_MS)
                visible = !visible
                emulator.setCursorBlinkState(visible)
                redrawRequests.trySend(Unit)
            }
        }
    }

    val latestSize by rememberUpdatedState(measuredSize)
    // beginConnectIfNeeded no-ops after the first call, so recomposition calling it again is fine.
    LaunchedEffect(sessionId) {
        val first = snapshotFlow { latestSize }.filterNotNull().first()
        sessionManager.beginConnectIfNeeded(sessionId, first.cols, first.rows, first.cellWidthPx, first.cellHeightPx)
    }

    LaunchedEffect(connection) {
        snapshotFlow { latestSize }.filterNotNull().debounce(150).collect { size ->
            view.emulator?.let { if (it.mColumns != size.cols || it.mRows != size.rows) view.gridChanges() }
            connection.resize(size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
            // The screen kept from before a drop has no connection left to resize it.
            view.emulator?.takeIf { it !== connection.emulatorOrNull && size.cols >= 2 && size.rows >= 2 }
                ?.resize(size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
            // Wider lines wrap less: the Scrollback may now be shorter than the view was scrolled back.
            view.scrollBy(0)
            sessionManager.updateSize(sessionId, size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
        }
    }

    // Everything typed goes through here. It answers what is on the live screen, so that is shown.
    fun send(text: String) {
        view.scrollToBottom()
        typed.intValue++
        connection.write(text)
    }

    fun paste() {
        view.scrollToBottom()
        connection.onPasteTextFromClipboard()
    }

    fun sendText(text: String) {
        // The keyboard's own paste arrives here as typed text; it gets the same treatment as the
        // PASTE key: bracketed, with ESC and C1 stripped. A pending latch is spent on it, not applied.
        val emulator = connection.emulatorOrNull
        val ctrl = view.ctrlLatched
        val alt = view.altLatched
        if (text.isNotEmpty()) {
            view.ctrlLatched = false
            view.altLatched = false
        }
        if (emulator != null && isPasteLike(text)) {
            view.scrollToBottom()
            emulator.paste(text)
            return
        }
        // The latch is a one-shot modifier for the next keypress, not the next batch: a fast burst
        // can coalesce several characters into one delta, and only the first of those was actually
        // typed while the modifier was held.
        send(applyLatchedModifiers(text, ctrl = ctrl, alt = alt).replace('\n', '\r'))
    }

    /** The engine's bytes for a key, in the cursor and keypad modes the program chose. */
    fun sendKey(keyCode: Int, modifiers: Int) {
        val emulator = connection.emulatorOrNull
        KeyHandler.getCode(
            keyCode,
            modifiers,
            emulator?.isCursorKeysApplicationMode ?: false,
            emulator?.isKeypadApplicationMode ?: false,
        )?.let { send(it) }
    }

    fun latchedModifiers(): Int =
        (if (view.ctrlLatched) KeyHandler.KEYMOD_CTRL else 0) or (if (view.altLatched) KeyHandler.KEYMOD_ALT else 0)

    fun sendSpecialKey(keyCode: Int, extraModifiers: Int = 0) {
        val keyMode = extraModifiers or latchedModifiers()
        view.ctrlLatched = false
        view.altLatched = false
        sendKey(keyCode, keyMode)
    }

    // TerminalEmulator.sendMouseEvent picks SGR 1006 vs. legacy X10 internally from DECSET state;
    // this only converts a pixel offset to the 1-based column and row it expects.
    fun sendMouse(button: Int, offset: Offset, pressed: Boolean) {
        val emulator = view.emulator ?: return
        val metrics = cells ?: return
        // A flick can outlast the program it scrolled, and the engine would send this to its Shell.
        if (!emulator.isMouseTrackingActive()) return
        emulator.sendMouseEvent(
            button,
            metrics.column(offset.x).coerceIn(0, emulator.mColumns - 1) + 1,
            metrics.row(offset.y).coerceIn(0, emulator.mRows - 1) + 1,
            pressed,
        )
    }

    // One wheel step per WHEEL_ROWS_PER_STEP rows of finger travel. At a step per row, tmux's text ran
    // five times ahead of the finger.
    fun sendMouseWheel(offset: Offset, dy: Float) {
        val metrics = cells ?: return
        val (notches, remainder) = dragRows(view.scrollRemainderPx + dy, metrics.height * WHEEL_ROWS_PER_STEP)
        view.scrollRemainderPx = remainder
        // The app redraws the rows under a selection, which would then mark other text.
        if (notches != 0) view.selection.clear()
        repeat(abs(notches)) { sendMouse(wheelButton(notches), offset, pressed = true) }
    }

    fun onDrag(dy: Float) {
        val metrics = cells ?: return
        val (rows, remainder) = dragRows(view.scrollRemainderPx + dy, metrics.height)
        view.scrollRemainderPx = remainder
        if (view.emulator?.isAlternateBufferActive == true) {
            // The alternate screen (less, man, vim, tmux without mouse) has no scrollback to show:
            // send ↑ or ↓ a row at a time instead, as other terminals do, in the app's own
            // cursor-key mode. A latched Ctrl or Alt waits for a key the user presses, and the app
            // redraws the rows under a selection.
            if (rows != 0) view.selection.clear()
            repeat(abs(rows)) { sendKey(arrowFor(rows), modifiers = 0) }
        } else {
            view.scrollBy(rows)
        }
    }

    fun onTap(offset: Offset) {
        // A tap outside a selection dismisses it, and does nothing else.
        if (view.selection.selection != null) {
            view.selection.clear()
            return
        }
        val emulator = view.emulator
        val metrics = cells
        val link = if (emulator != null && metrics != null) {
            val row = metrics.row(offset.y).coerceIn(0, emulator.mRows - 1)
            linkAt(emulator, row + view.topRow, metrics.column(offset.x).coerceIn(0, emulator.mColumns - 1))
        } else null
        if (link != null) {
            detectedLink = link
        } else {
            showKeyboard()
        }
    }

    fun shareSelection(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, null))
    }

    // See openableUri for which links may be opened at all, and why only http(s).
    fun openLink(link: TerminalLink) {
        val uri = link.openableUri()?.toUri() ?: return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        }
    }

    // imePadding lives on KeyRow below, not on this Column - see that call site.
    Column(modifier = modifier) {
        if (search.open) {
            TerminalSearchBar(
                query = search.query,
                onQueryChange = { search.query = it },
                matchCount = search.matches.size,
                matchIndex = search.index,
                onNext = { jumpToMatch(search.index + 1) },
                onPrevious = { jumpToMatch(search.index - 1) },
                onClose = search::hide,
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
                    .background(TerminalScheme.backgroundColor)
                    // Before the gestures, so touch offsets are measured from the grid's own edge.
                    .padding(horizontal = TerminalSideInset)
                    // Preview rather than onKeyEvent: claims the event before
                    // TerminalInputCapture's BasicTextField, so Ctrl+C isn't first eaten by the
                    // field's own copy shortcut.
                    .onPreviewKeyEvent { event ->
                        val emulator = view.emulator
                        val bytes = hardwareKeyCode(
                            event = event,
                            cursorApp = emulator?.isCursorKeysApplicationMode ?: false,
                            keypadApp = emulator?.isKeypadApplicationMode ?: false,
                            latched = latchedModifiers(),
                        )
                        if (bytes != null) {
                            view.ctrlLatched = false
                            view.altLatched = false
                            send(bytes)
                        }
                        bytes != null
                    }
                    .terminalGestures(
                        onScrollStart = { view.scrollRemainderPx = 0f },
                        onDrag = { onDrag(it) },
                        onPinch = { scale -> view.zoomBy(scale) },
                        onTap = { onTap(it) },
                        onLongPress = { offset ->
                            val emulator = view.emulator
                            val metrics = cells
                            if (emulator != null && metrics != null) {
                                view.selection.selectWord(emulator, metrics, view.topRow, offset)
                            }
                        },
                        onLongPressDrag = { offset ->
                            val emulator = view.emulator
                            val metrics = cells
                            if (emulator != null && metrics != null) {
                                view.selection.extendTo(emulator, metrics, view.topRow, offset)
                            }
                        },
                        isMouseReportingActive = { view.emulator?.isMouseTrackingActive() ?: false },
                        onMouseClick = { offset ->
                            // A tap outside a selection dismisses it, and does nothing else.
                            if (view.selection.selection != null) {
                                view.selection.clear()
                            } else {
                                sendMouse(TerminalEmulator.MOUSE_LEFT_BUTTON, offset, pressed = true)
                                sendMouse(TerminalEmulator.MOUSE_LEFT_BUTTON, offset, pressed = false)
                                showKeyboard()
                            }
                        },
                        onMouseWheel = { offset, dy -> sendMouseWheel(offset, dy) },
                    ),
            ) {
                TerminalCanvas(
                    emulator = view.emulator,
                    frame = frame,
                    onMeasured = { newGrid, newCells ->
                        grid = newGrid
                        cells = newCells
                    },
                    modifier = Modifier.matchParentSize(),
                    fontSizeSp = view.fontSizeSp.sp,
                    typeface = typeface,
                    topRow = view.topRow,
                    selection = view.selection.selection,
                    // Every other colour comes from emulator.mColors.
                    selectionColor = TerminalScheme.selectionHighlight,
                    searchHighlights = view::searchHighlights,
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
                        // As a key, so a latched Alt or Ctrl goes with the first (Alt: delete a word).
                        if (n > 0) sendSpecialKey(KeyEvent.KEYCODE_DEL)
                        if (n > 1) send("\u007F".repeat(n - 1))
                    },
                    // See TerminalInputCapture for why the field carries this instead of the canvas.
                    // Named per session with its user@host:port, so several can be told apart.
                    accessibilityLabel = "Terminal, ${summary.label}",
                    screenText = screenText,
                    modifier = Modifier.matchParentSize(),
                )
                TerminalSelectionOverlay(
                    state = view.selection,
                    emulator = view.emulator,
                    cells = cells,
                    topRow = view.topRow,
                    onCopy = { text -> copyToClipboard(context, text) },
                    onPaste = { paste() },
                    onShare = ::shareSelection,
                )
                detectedLink?.let { link ->
                    LinkActionDialog(
                        link = link,
                        onOpen = { openLink(link); detectedLink = null },
                        onCopy = { copyToClipboard(context, link.text); detectedLink = null },
                        onDismiss = { detectedLink = null },
                    )
                }
            }
            // A sibling of the gesture-bearing Box, not a descendant of it - terminalGestures
            // consumes every down on the Initial pass, which would otherwise swallow the tap.
            if (view.topRow < 0) {
                JumpToBottomBadge(
                    linesBack = -view.topRow,
                    onClick = view::scrollToBottom,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp),
                )
            }
            notice()
        }
        // `imePadding()` belongs here, on the Key Row, never on the outer Column. With it on
        // the Column - whose other child is a `weight(1f)` Box - each frame of the IME-hide
        // animation recomputes the remaining-space split from a bottom padding that is itself still
        // animating. If one frame's inset makes the padding read larger than the Column's height,
        // `weight(1f)` clamps the terminal to zero for that frame and the key bar is placed
        // immediately after it, at the top, which reads as a second key bar flashing. Padding only
        // this one removes the weighted sibling from the equation.
        KeyRow(
            ctrlLatched = view.ctrlLatched,
            altLatched = view.altLatched,
            onCtrlToggle = { view.ctrlLatched = !view.ctrlLatched },
            onAltToggle = { view.altLatched = !view.altLatched },
            onSpecialKey = { keyCode, extraModifiers -> sendSpecialKey(keyCode, extraModifiers) },
            modifier = Modifier.imePadding(),
            sessionKey = sessionKey,
            // Connecting, failed or ended: nothing would receive the keys.
            keysEnabled = summary.status == SessionStatus.CONNECTED,
        )
    }

    // The keyboard waits for the session. Up while connecting, it covered the progress and the
    // failure card behind it, and Android could bring it back from the last run. So: down on
    // arrival unless connected, and up once when this session first connects. A drop later leaves
    // it alone, and so does the user showing it themselves while connecting.
    val connected = summary.status == SessionStatus.CONNECTED
    var keyboardRaisedFor by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(sessionId, connected) {
        if (connected) {
            // Not from under someone typing in the search bar when a drop is repaired.
            if (!search.open) focusRequester.requestFocus()
            if (keyboardRaisedFor != sessionId) {
                keyboardRaisedFor = sessionId
                keyboardController?.show()
            }
        } else if (keyboardRaisedFor != sessionId) {
            keyboardController?.hide()
        }
    }
}

/** Programs move about 3 lines a step (vim) and tmux 5: the text runs 1.5 to 2.5 times ahead of the finger. */
private const val WHEEL_ROWS_PER_STEP = 2
private const val SEARCH_TYPING_PAUSE_MS = 200L
private const val SEARCH_REFRESH_MS = 300L
private const val SCREEN_TEXT_MS = 400L

/** Whether any accessibility service (a screen reader, a switch) is running, followed live. */
@Composable
private fun rememberAccessibilityOn(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var on by remember(manager) { mutableStateOf(manager?.isEnabled == true) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.AccessibilityStateChangeListener { on = it }
        manager?.addAccessibilityStateChangeListener(listener)
        onDispose { manager?.removeAccessibilityStateChangeListener(listener) }
    }
    return on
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
