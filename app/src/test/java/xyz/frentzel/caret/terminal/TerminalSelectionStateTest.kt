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
}
