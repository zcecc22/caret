package xyz.frentzel.caret.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.termux.terminal.TerminalEmulator

/** Coordinates throughout are [TerminalSelection]'s external row system, same as `topRow`. */
class TerminalSelectionState {
    var selection by mutableStateOf<TerminalSelection?>(null)
        private set

    // Sub-cell remainder of each handle's drag since its last full-cell step, so a slow drag still
    // eventually crosses a boundary instead of rounding to zero every event. Per-handle, so
    // dragging one doesn't consume the other's accumulated remainder.
    private var startRemainderPx = Offset.Zero
    private var endRemainderPx = Offset.Zero

    /** The word a long press took: [extendTo] never lets go of it. */
    private var anchor: TerminalSelection? = null

    fun clear() {
        selection = null
        anchor = null
    }

    fun selectWord(
        emulator: TerminalEmulator,
        cells: CellMetrics,
        topRow: Int,
        offset: Offset
    ) {
        val col = cells.column(offset.x).coerceIn(0, emulator.mColumns - 1)
        val screenRow = cells.row(offset.y).coerceIn(0, emulator.mRows - 1)
        startRemainderPx = Offset.Zero
        endRemainderPx = Offset.Zero
        selection = wordSelectionAt(emulator, col, screenRow + topRow)
        anchor = selection
    }

    /** From the long-pressed word to the cell under the finger, in either direction. */
    fun extendTo(emulator: TerminalEmulator, cells: CellMetrics, topRow: Int, offset: Offset) {
        val word = anchor ?: return
        val row = cells.row(offset.y).coerceIn(0, emulator.mRows - 1) + topRow
        val col = cells.column(offset.x).coerceIn(0, emulator.mColumns - 1)
        val character = characterColumns(emulator, row, col)
        selection = when {
            row < word.startRow || (row == word.startRow && col < word.startCol) -> word.copy(startCol = character.first, startRow = row)
            row > word.endRow || (row == word.endRow && col > word.endCol) -> word.copy(endCol = character.last, endRow = row)
            else -> word
        }
    }

    fun selectAll(emulator: TerminalEmulator) {
        startRemainderPx = Offset.Zero
        endRemainderPx = Offset.Zero
        selection = TerminalSelection(
            0,
            -emulator.screen.activeTranscriptRows,
            emulator.mColumns - 1,
            emulator.mRows - 1
        )
    }

    fun shiftForScroll(scrolled: Int) {
        fun TerminalSelection.shifted() = copy(startRow = startRow - scrolled, endRow = endRow - scrolled)
        selection = selection?.shifted()
        anchor = anchor?.shifted()
    }

    fun selectedText(emulator: TerminalEmulator): String? {
        val sel = selection?.normalized() ?: return null
        return emulator.getSelectedText(sel.startCol, sel.startRow, sel.endCol, sel.endRow)
    }

    /**
     * A handle is clamped so it cannot cross the other: dragging start past end holds it at end's
     * position instead of swapping which handle is "start". It then lands on the edge of the character
     * there, and what that takes from the drag stays in the remainder, or a slow drag could never
     * cross a wide character.
     */
    fun dragHandle(
        emulator: TerminalEmulator,
        cells: CellMetrics,
        isStart: Boolean,
        dx: Float,
        dy: Float
    ) {
        val sel = selection ?: return
        val remainder = if (isStart) startRemainderPx else endRemainderPx
        val newRemainder = Offset(remainder.x + dx, remainder.y + dy)
        val colDelta = (newRemainder.x / cells.width).toInt()
        val rowDelta = (newRemainder.y / cells.height).toInt()
        if (colDelta == 0 && rowDelta == 0) {
            if (isStart) startRemainderPx = newRemainder else endRemainderPx = newRemainder
            return
        }
        val settled = Offset(
            newRemainder.x - colDelta * cells.width,
            newRemainder.y - rowDelta * cells.height
        )
        if (isStart) startRemainderPx = settled else endRemainderPx = settled

        val minRow = -emulator.screen.activeTranscriptRows
        val maxRow = emulator.mRows - 1
        val maxCol = emulator.mColumns - 1

        selection =
            if (isStart) {
                var row = (sel.startRow + rowDelta).coerceIn(minRow, maxRow)
                var col = (sel.startCol + colDelta).coerceIn(0, maxCol)
                if (row > sel.endRow) row = sel.endRow
                if (row == sel.endRow && col > sel.endCol) col = sel.endCol
                val edge = characterColumns(emulator, row, col).first
                startRemainderPx += Offset((col - edge) * cells.width, 0f)
                sel.copy(startRow = row, startCol = edge)
            } else {
                var row = (sel.endRow + rowDelta).coerceIn(minRow, maxRow)
                var col = (sel.endCol + colDelta).coerceIn(0, maxCol)
                if (row < sel.startRow) row = sel.startRow
                if (row == sel.startRow && col < sel.startCol) col = sel.startCol
                val edge = characterColumns(emulator, row, col).last
                endRemainderPx += Offset((col - edge) * cells.width, 0f)
                sel.copy(endRow = row, endCol = edge)
            }
    }
}

@Composable
fun rememberTerminalSelectionState(): TerminalSelectionState = remember { TerminalSelectionState() }
