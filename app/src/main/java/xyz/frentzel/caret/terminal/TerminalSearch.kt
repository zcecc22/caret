package xyz.frentzel.caret.terminal

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.termux.terminal.TerminalEmulator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * A search hit, from ([startRow], [startCol]) up to but not including ([endRow], [endCol]), in cells.
 * Rows are absolute, as [TerminalViewState.absoluteTop] counts them.
 */
data class TerminalMatch(val startRow: Int, val startCol: Int, val endRow: Int, val endCol: Int)

/**
 * Case-insensitive substring search, one [TerminalMatch] per occurrence rather than per row, so two
 * hits on the same row still count as two for "n of m". A wrapped line is searched as one, so text
 * the screen's edge happened to split is found. [firstRow] is the number of the first of [rows].
 */
internal fun findMatches(rows: List<BufferRow>, query: String, firstRow: Int = 0): List<TerminalMatch> {
    if (query.isEmpty()) return emptyList()
    val matches = mutableListOf<TerminalMatch>()
    var first = 0
    while (first < rows.size) {
        var last = first
        while (last < rows.lastIndex && rows[last].wraps) last++
        val line = LogicalLine(rows.subList(first, last + 1), firstRow + first)
        var index = line.text.indexOf(query, ignoreCase = true)
        while (index >= 0) {
            val start = line.cellOf(index)
            val end = line.cellAfter(index + query.length - 1)
            matches += TerminalMatch(start.row, start.column, end.row, end.column)
            index = line.text.indexOf(query, index + 1, ignoreCase = true)
        }
        first = last + 1
    }
    return matches
}

/** Rows read from the buffer before letting a frame through. */
private const val ROWS_PER_CHUNK = 500

/**
 * The search bar's state for one session, and the search itself. The buffer is only touched on Main,
 * like every emulator access, but a chunk at a time, and the matching runs off it: 50,000 lines of
 * Scrollback read in one go would freeze the screen.
 */
@Stable
class TerminalSearch {
    var open by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
    var matches by mutableStateOf(emptyList<TerminalMatch>())
        private set
    var index by mutableIntStateOf(0)

    /** The query whose first match was already scrolled to: a rotation keeps the place. */
    var landedOn: String? = null

    /** What [matches] was found in. While these hold, a row that has left the screen can't change. */
    private data class Scope(
        val emulator: TerminalEmulator,
        val columns: Int,
        val rows: Int,
        val alternateScreen: Boolean,
        val query: String,
    )

    private var scope: Scope? = null

    // Rows above this absolute row were already off the screen when they were searched.
    private var settledTo = 0
    private val oneAtATime = Mutex()

    fun show() {
        open = true
    }

    fun hide() {
        open = false
        landedOn = null
    }

    private fun scopeOf(emulator: TerminalEmulator) =
        Scope(emulator, emulator.mColumns, emulator.mRows, emulator.isAlternateBufferActive, query)

    /** False once the buffer was reflowed or swapped: [matches] then point at the wrong text. */
    fun isCurrent(emulator: TerminalEmulator): Boolean = scope == scopeOf(emulator)

    /**
     * Brings [matches] up to date with [view]'s screen. Only the first search of a query reads the
     * whole buffer; after that, only the rows that were on the screen last time, and newer ones.
     */
    suspend fun refresh(view: TerminalViewState) = oneAtATime.withLock {
        val emulator = view.emulator
        if (!open || query.isEmpty() || emulator == null) {
            scope = null
            matches = emptyList()
            index = 0
            return@withLock
        }
        val searching = scopeOf(emulator)
        val known = scope == searching
        // Only the grid changed (the keyboard went, the phone turned): the same matches, in the same order.
        val resized = scope?.copy(columns = searching.columns, rows = searching.rows) == searching
        val top = view.absoluteTop
        fun oldest() = view.absoluteTop - emulator.screen.activeTranscriptRows
        fun wrapsInto(row: Int) = emulator.screen.getLineWrap(row - 1 - view.absoluteTop)

        var first = if (known) settledTo.coerceAtLeast(oldest()) else oldest()
        while (first > oldest() && wrapsInto(first)) first--
        val rows = mutableListOf<BufferRow>()
        while (true) {
            if (scopeOf(emulator) != searching || view.emulator !== emulator) return@withLock
            // Output that arrived since the last chunk can have pushed the oldest rows out.
            if (first + rows.size < oldest()) {
                first = oldest()
                rows.clear()
            }
            val end = view.absoluteTop + emulator.mRows
            val from = first + rows.size
            for (row in from until minOf(end, from + ROWS_PER_CHUNK)) rows += emulator.bufferRow(row - view.absoluteTop)
            if (first + rows.size >= end) break
            yield()
        }
        val oldest = oldest()
        val found = withContext(Dispatchers.Default) { findMatches(rows, searching.query, first) }
        if (scopeOf(emulator) != searching) return@withLock

        val selected = matches.getOrNull(index)
        val kept = if (known) matches.filter { it.startRow in oldest until first } else emptyList()
        matches = kept + found
        scope = searching
        settledTo = top
        val lastIndex = (matches.size - 1).coerceAtLeast(0)
        index = when {
            // Rows are numbered anew, so by its place in the list and not by its position.
            !known -> if (resized) index.coerceIn(0, lastIndex) else 0
            else -> matches.indexOf(selected).takeIf { it >= 0 } ?: index.coerceIn(0, lastIndex)
        }
    }
}
