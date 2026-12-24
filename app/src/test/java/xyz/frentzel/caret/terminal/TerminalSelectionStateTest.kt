package xyz.frentzel.caret.terminal

import androidx.compose.ui.geometry.Offset
import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

/** A hold takes the word; dragging on from there extends it, never past letting go of that word. */
class TerminalSelectionStateTest {
    private val emulator =
        TerminalEmulator(NoopTerminalOutput(), 40, 6, 0, 0, 100, NoopTerminalClient()).apply {
            val text = "one two three\r\nfour five six\r\n".toByteArray()
            append(text, text.size)
        }
    private val cells = CellMetrics(width = 10f, height = 20, top = 0)
    private val state = TerminalSelectionState()

    private fun at(column: Int, row: Int) = Offset(column * 10f + 5f, row * 20f + 10f)

    private fun dragTo(column: Int, row: Int): String? {
        state.extendTo(emulator, cells, topRow = 0, at(column, row))
        return state.selectedText(emulator)
    }

    @Test
    fun `it follows the finger both ways and back`() {
        state.selectWord(emulator, cells, topRow = 0, at(5, 0))
        assertEquals("two", state.selectedText(emulator))
        assertEquals("two thr", dragTo(10, 0))
        assertEquals("two three\nfour", dragTo(3, 1))
        assertEquals("one two", dragTo(0, 0))
        assertEquals("two", dragTo(5, 0))
    }

    @Test
    fun `output scrolling the screen takes the word along`() {
        state.selectWord(emulator, cells, topRow = 0, at(1, 1))
        assertEquals("four", state.selectedText(emulator))
        state.shiftForScroll(1)
        state.extendTo(emulator, cells, topRow = 0, at(6, 0))
        assertEquals(TerminalSelection(0, 0, 6, 0), state.selection)
    }

    private fun screenOf(text: String) =
        TerminalEmulator(NoopTerminalOutput(), 40, 6, 0, 0, 100, NoopTerminalClient()).apply {
            val bytes = text.toByteArray()
            append(bytes, bytes.size)
        }

    /** As macOS sends file names: the accent is a character of its own that takes no column. */
    @Test
    fun `a combining accent before the word does not move the selection`() {
        val screen = screenOf("cafe\u0301 one two")
        state.selectWord(screen, cells, topRow = 0, at(10, 0))
        assertEquals("two", state.selectedText(screen))
        assertEquals(TerminalSelection(9, 0, 11, 0), state.selection)
    }

    @Test
    fun `either half of a wide character is that character`() {
        val screen = screenOf("\u4f60 \u597d")
        for (column in 0..1) {
            state.selectWord(screen, cells, topRow = 0, at(column, 0))
            assertEquals("column $column", "\u4f60", state.selectedText(screen))
            assertEquals(TerminalSelection(0, 0, 1, 0), state.selection)
        }
    }

    @Test
    fun `an end on a wide character takes all of it and no more`() {
        val screen = screenOf("ab \u4f60\u597d")
        state.selectWord(screen, cells, topRow = 0, at(0, 0))
        for (column in 3..4) {
            state.extendTo(screen, cells, topRow = 0, at(column, 0))
            assertEquals("column $column", "ab \u4f60", state.selectedText(screen))
        }
        // Stays on the grid at the last column, too.
        val full = screenOf("a" + " ".repeat(37) + "\u597d")
        state.selectWord(full, cells, topRow = 0, at(0, 0))
        state.extendTo(full, cells, topRow = 0, at(39, 0))
        assertEquals(39, state.selection!!.endCol)
    }

    @Test
    fun `a slow handle drag crosses a wide character`() {
        val screen = screenOf("ab \u4f60\u597d cd")
        state.selectWord(screen, cells, topRow = 0, at(0, 0))
        val ends = List(9) { state.dragHandle(screen, cells, isStart = false, dx = 10f, dy = 0f); state.selection!!.endCol }
        assertEquals(listOf(2, 4, 4, 6, 6, 7, 8, 9, 10), ends)
        val back = List(6) { state.dragHandle(screen, cells, isStart = false, dx = -10f, dy = 0f); state.selection!!.endCol }
        assertEquals(listOf(9, 8, 7, 6, 6, 4), back)
    }
}
