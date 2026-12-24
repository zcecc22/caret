package xyz.frentzel.caret.terminal

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.termux.terminal.TerminalEmulator

/**
 * How one session's screen is being looked at: scroll position, zoom, selection, search and latched
 * modifiers. Kept by [TerminalViewStates] rather than by the composable, so rotating the phone or
 * switching sessions doesn't lose the place. Main thread only, like the emulator it reads.
 */
@Stable
class TerminalViewState {
    var emulator by mutableStateOf<TerminalEmulator?>(null)
        private set

    /** The external row at the top of the view: 0 is the live screen, negative is scrollback. */
    var topRow by mutableIntStateOf(0)
        private set

    var fontSizeSp by mutableFloatStateOf(DEFAULT_TERMINAL_TEXT_SIZE_SP.value)
        private set
    private var fontSizeSetting: Float? = null

    var ctrlLatched by mutableStateOf(false)
    var altLatched by mutableStateOf(false)

    val selection = TerminalSelectionState()
    val search = TerminalSearch()

    /** A drag's part of a row, carried to the next move so a slow swipe adds up to whole rows. */
    var scrollRemainderPx = 0f

    private var scrolledOff = 0
    private var onAlternateScreen = false

    /**
     * The live screen's top, counted in rows since this emulator started, so it only ever grows. A
     * row keeps its absolute number as output scrolls it back; its external one changes each time.
     */
    val absoluteTop: Int get() = scrolledOff + (emulator?.scrollCounter ?: 0)

    private val scrollback: Int get() = emulator?.screen?.activeTranscriptRows ?: 0

    /** Shows [next]'s screen. A different emulator is a different buffer, so nothing may point into the old one. */
    fun show(next: TerminalEmulator?) {
        if (next === emulator) return
        emulator = next
        topRow = 0
        scrolledOff = 0
        onAlternateScreen = next?.isAlternateBufferActive == true
        selection.clear()
    }

    /** The engine is about to wrap its lines again, which moves the text away from under a selection. */
    fun gridChanges() = selection.clear()

    /** Positive [rows] shows older lines. */
    fun scrollBy(rows: Int) {
        topRow = (topRow - rows).coerceIn(-scrollback, 0)
    }

    fun scrollToBottom() {
        topRow = 0
    }

    /** Scrolls so that [match] is on the screen, at the top if it is in the scrollback. */
    fun scrollTo(match: TerminalMatch) {
        topRow = (match.startRow - absoluteTop).coerceIn(-scrollback, 0)
    }

    /** What to paint for the open search: the hits on screen, the current one in the accent. */
    fun searchHighlights(): List<SearchHighlight> {
        val emulator = emulator ?: return emptyList()
        if (!search.open || !search.isCurrent(emulator)) return emptyList()
        val top = absoluteTop
        val shown = (top + topRow) until (top + topRow + emulator.mRows)
        return search.matches.mapIndexedNotNull { i, m ->
            if (m.endRow < shown.first || m.startRow > shown.last) return@mapIndexedNotNull null
            val color = if (i == search.index) TerminalScheme.searchCurrent else TerminalScheme.searchMatch
            SearchHighlight(m.startRow - top, m.startCol, m.endRow - top, m.endCol, color)
        }
    }

    /**
     * After output: a scrolled-back view and the selection stay on the text they were on. When the
     * live screen scrolls, external rows are renumbered, so both move by as many rows. The
     * engine's counter is the rows since it was last cleared, so it is always cleared here.
     *
     * Neither may outlive its rows: the alternate screen has no Scrollback and its own text, and a
     * program can clear the Scrollback (`clear` does).
     */
    fun followOutput() {
        val emulator = emulator ?: return
        val scrolled = emulator.scrollCounter
        if (scrolled != 0) {
            if (topRow < 0) scrollBy(scrolled)
            selection.shiftForScroll(scrolled)
        }
        scrolledOff += scrolled
        emulator.clearScrollCounter()
        scrollBy(0)
        val swapped = emulator.isAlternateBufferActive != onAlternateScreen
        onAlternateScreen = emulator.isAlternateBufferActive
        val lastSelectedRow = selection.selection?.normalized()?.endRow
        if (swapped || (lastSelectedRow != null && lastSelectedRow < -scrollback)) selection.clear()
    }

    fun zoomBy(scale: Float) {
        fontSizeSp = (fontSizeSp * scale).coerceIn(FONT_SIZE_SP_RANGE.start, FONT_SIZE_SP_RANGE.endInclusive)
    }

    /** The Settings size, applied when it changes: a pinch on this session holds until then. */
    fun useFontSizeSetting(sizeSp: Float) {
        if (fontSizeSetting == sizeSp) return
        fontSizeSetting = sizeSp
        fontSizeSp = sizeSp
    }
}

/** One [TerminalViewState] per open session, for as long as the activity's task is around. */
class TerminalViewStates : ViewModel() {
    private val states = mutableMapOf<Long, TerminalViewState>()

    fun of(sessionId: Long): TerminalViewState = states.getOrPut(sessionId) { TerminalViewState() }

    fun keepOnly(sessionIds: Set<Long>) {
        states.keys.retainAll(sessionIds)
    }
}
