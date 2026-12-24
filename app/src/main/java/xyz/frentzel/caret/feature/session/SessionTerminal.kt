package xyz.frentzel.caret.feature.session

import android.content.Intent
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.termux.terminal.KeyHandler
import com.termux.terminal.TerminalEmulator
import kotlin.math.abs
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.isActive
import xyz.frentzel.caret.core.prefs.SessionLayoutPreferences
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.core.prefs.WheelSpeedPreferences
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.ssh.TerminalSize
import xyz.frentzel.caret.terminal.CellMetrics
import xyz.frentzel.caret.terminal.FloatingKeyboardToggle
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
import xyz.frentzel.caret.terminal.shouldHideKeyBar
import xyz.frentzel.caret.terminal.terminalGestures
import xyz.frentzel.caret.terminal.wheelButton
import xyz.frentzel.caret.ui.design.MachineText

/**
 * One session's terminal and key row. Reads live state from [sessionManager], and keeps what the user
 * did to the view in [view], which outlives this composable.
 */
// WindowInsets.isImeVisible is @ExperimentalLayoutApi - the key bar's keyboard button needs to know
// whether the IME is up to decide between showing and hiding it, and there is no stable equivalent.
// FlowPreview: sample and debounce.
@OptIn(ExperimentalLayoutApi::class, FlowPreview::class)
@Composable
internal fun SessionTabBody(
    sessionId: Long,
    sessionManager: SessionManager,
    view: TerminalViewState,
    modifier: Modifier = Modifier,
    pill: @Composable () -> Unit = {},
) {
    val summaries by sessionManager.summaries.collectAsState()
    val summary = summaries.firstOrNull { it.id == sessionId } ?: return
    val connection = summary.connection
    val search = view.search
    val context = LocalContext.current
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
            view.ctrlLatched = false
            view.altLatched = false
        }
    }

    val wheelSpeed by rememberPrefState { WheelSpeedPreferences.get(it) }
    var detectedLink by remember { mutableStateOf<TerminalLink?>(null) }
    val redrawRequests = remember { Channel<Unit>(Channel.CONFLATED) }
    val frame = remember { mutableIntStateOf(0) }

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
        jumpToMatch(0)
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

    // TerminalEmulator has no internal blink timer, only the boolean, so this loop is the schedule.
    // setCursorBlinkingEnabled is re-applied live rather than trusting what connect() baked in, so
    // toggling the setting reaches an open session - unlike cursor style and scrollback depth,
    // which the engine reads only at connection time.
    LaunchedEffect(view.emulator, profile.cursorBlink) {
        val emulator = view.emulator ?: return@LaunchedEffect
        emulator.setCursorBlinkingEnabled(profile.cursorBlink)
        if (!profile.cursorBlink) return@LaunchedEffect
        var visible = true
        while (isActive) {
            delay(530)
            visible = !visible
            emulator.setCursorBlinkState(visible)
            redrawRequests.trySend(Unit)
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
            connection.resize(size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
            // The screen kept from before a drop has no connection left to resize it.
            view.emulator?.takeIf { it !== connection.emulatorOrNull && size.cols >= 2 && size.rows >= 2 }
                ?.resize(size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
            sessionManager.updateSize(sessionId, size.cols, size.rows, size.cellWidthPx, size.cellHeightPx)
        }
    }

    // Everything typed goes through here. It answers what is on the live screen, so that is shown.
    fun send(text: String) {
        view.scrollToBottom()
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

    fun sendSpecialKey(keyCode: Int, extraModifiers: Int = 0) {
        val emulator = connection.emulatorOrNull
        val keyMode = extraModifiers or
            (if (view.ctrlLatched) KeyHandler.KEYMOD_CTRL else 0) or (if (view.altLatched) KeyHandler.KEYMOD_ALT else 0)
        view.ctrlLatched = false
        view.altLatched = false
        KeyHandler.getCode(
            keyCode,
            keyMode,
            emulator?.isCursorKeysApplicationMode ?: false,
            emulator?.isKeypadApplicationMode ?: false,
        )?.let(::send)
    }

    // TerminalEmulator.sendMouseEvent picks SGR 1006 vs. legacy X10 internally from DECSET state;
    // this only converts a pixel offset to the 1-based column and row it expects.
    fun sendMouse(button: Int, offset: Offset, pressed: Boolean) {
        val emulator = view.emulator ?: return
        val metrics = cells ?: return
        emulator.sendMouseEvent(
            button,
            metrics.column(offset.x).coerceIn(0, emulator.mColumns - 1) + 1,
            metrics.row(offset.y).coerceIn(0, emulator.mRows - 1) + 1,
            pressed,
        )
    }

    // One wheel step per `rowsPerStep` rows of finger travel: tmux moves 5 lines a step, so at a
    // step per row the text ran five times ahead of the finger.
    fun sendMouseWheel(offset: Offset, dy: Float) {
        val metrics = cells ?: return
        val (notches, remainder) = dragRows(view.scrollRemainderPx + dy, metrics.height * wheelSpeed.rowsPerStep)
        view.scrollRemainderPx = remainder
        repeat(abs(notches)) { sendMouse(wheelButton(notches), offset, pressed = true) }
    }

    fun onDrag(dy: Float) {
        val metrics = cells ?: return
        val (rows, remainder) = dragRows(view.scrollRemainderPx + dy, metrics.height)
        view.scrollRemainderPx = remainder
        if (view.emulator?.isAlternateBufferActive == true) {
            // The alternate screen (less, man, vim, tmux without mouse) has no scrollback to show:
            // send ↑ or ↓ a row at a time instead, as other terminals do, in the app's own
            // cursor-key mode.
            repeat(abs(rows)) { sendSpecialKey(arrowFor(rows)) }
        } else {
            view.scrollBy(rows)
        }
    }

    fun onTap(offset: Offset) {
        val emulator = view.emulator
        val metrics = cells
        val link = if (emulator != null && metrics != null) {
            val row = metrics.row(offset.y).coerceIn(0, emulator.mRows - 1)
            linkAt(emulator, row + view.topRow, metrics.column(offset.x).coerceIn(0, emulator.mColumns - 1))
        } else null
        if (link != null) {
            detectedLink = link
        } else {
            focusRequester.requestFocus()
            view.selection.clear() // tapping outside a selection dismisses it, same as Android's own text selection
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
                        val emulator = view.emulator
                        val bytes = hardwareKeyCode(
                            event = event,
                            cursorApp = emulator?.isCursorKeysApplicationMode ?: false,
                            keypadApp = emulator?.isKeypadApplicationMode ?: false,
                        )
                        if (bytes != null) send(bytes)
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
                        isMouseReportingActive = { view.emulator?.isMouseTrackingActive() ?: false },
                        onMouseClick = { offset ->
                            sendMouse(TerminalEmulator.MOUSE_LEFT_BUTTON, offset, pressed = true)
                            sendMouse(TerminalEmulator.MOUSE_LEFT_BUTTON, offset, pressed = false)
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
                    lineHeightMultiplier = profile.lineHeightMultiplier,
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
                    onBackspace = { n -> send("\u007F".repeat(n)) },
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
            ctrlLatched = view.ctrlLatched,
            altLatched = view.altLatched,
            onCtrlToggle = { view.ctrlLatched = !view.ctrlLatched },
            onAltToggle = { view.altLatched = !view.altLatched },
            onSpecialKey = { keyCode, extraModifiers -> sendSpecialKey(keyCode, extraModifiers) },
            onPaste = { paste() },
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

/** The strip under the grid that holds the floating pill and keyboard toggle (48dp) with the Key Row hidden. */
internal val FloatingStripPadding = 6.dp
internal val FloatingStripHeight = 48.dp + FloatingStripPadding * 2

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
