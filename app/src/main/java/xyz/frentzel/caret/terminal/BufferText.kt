package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import com.termux.terminal.WcWidth

/** One buffer row as text. [wraps]: the line it belongs to goes on in the next row. */
internal class BufferRow(val text: String, val wraps: Boolean)

/** [row] is external: 0 is the live screen's top, negative is scrollback. */
internal fun TerminalEmulator.bufferRow(row: Int): BufferRow =
    BufferRow(screen.getSelectedText(0, row, mColumns - 1, row), screen.getLineWrap(row))

/** A cell of the grid. */
internal data class Cell(val row: Int, val column: Int)

/**
 * A line as the program wrote it: [rows] joined, the terminal having broken it only because it ran
 * out of columns. [firstRow] numbers the first of them, in whatever coordinates the caller uses.
 *
 * Knows which cell each character came from. A character's index in [text] is not its column: rows
 * are joined, and a wide character (CJK, emoji) takes two cells.
 */
internal class LogicalLine(private val rows: List<BufferRow>, private val firstRow: Int) {
    val text: String = if (rows.size == 1) rows[0].text else rows.joinToString("") { it.text }

    // Only a line with a match needs them, and most lines of a search have none.
    private val cells: Array<IntArray> by lazy(LazyThreadSafetyMode.NONE) {
        val row = IntArray(text.length)
        val start = IntArray(text.length)
        val end = IntArray(text.length)
        var at = 0
        rows.forEachIndexed { offset, bufferRow ->
            var column = 0
            var i = 0
            while (i < bufferRow.text.length) {
                val codePoint = bufferRow.text.codePointAt(i)
                val next = column + WcWidth.width(codePoint).coerceAtLeast(0)
                // Both halves of a surrogate pair are the one cell.
                repeat(Character.charCount(codePoint)) {
                    row[at] = firstRow + offset
                    start[at] = column
                    end[at] = next
                    at++
                    i++
                }
                column = next
            }
        }
        arrayOf(row, start, end)
    }

    /** The cell the character at [index] starts in. */
    fun cellOf(index: Int): Cell = Cell(cells[0][index], cells[1][index])

    /** One past the last column of the character at [index]. */
    fun cellAfter(index: Int): Cell = Cell(cells[0][index], cells[2][index])
}

/**
 * How many rows each way a tapped line is followed. A URL is a few rows at most, and a file without
 * line breaks can wrap over the whole scrollback.
 */
private const val MAX_JOINED_ROWS = 40

/** The whole line that external [row] is part of. */
internal fun logicalLineAt(emulator: TerminalEmulator, row: Int): LogicalLine {
    val screen = emulator.screen
    var first = row
    while (first > -screen.activeTranscriptRows && row - first < MAX_JOINED_ROWS && screen.getLineWrap(first - 1)) first--
    var last = row
    while (last < emulator.mRows - 1 && last - row < MAX_JOINED_ROWS && screen.getLineWrap(last)) last++
    return LogicalLine((first..last).map(emulator::bufferRow), first)
}
