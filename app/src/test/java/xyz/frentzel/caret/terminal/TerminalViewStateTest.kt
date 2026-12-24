package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

class TerminalViewStateTest {
    private val emulator = TerminalEmulator(NoopTerminalOutput(), 40, 6, 0, 0, 100, NoopTerminalClient())
    private val view = TerminalViewState()

    private fun output(text: String) {
        val bytes = text.toByteArray()
        emulator.append(bytes, bytes.size)
        view.followOutput()
    }

    private fun scrolledBack() {
        view.show(emulator)
        output((1..50).joinToString("") { "line $it\r\n" })
        view.scrollBy(20)
        assertEquals(-20, view.topRow)
    }

    @Test
    fun `the alternate screen has no Scrollback to be scrolled into`() {
        scrolledBack()
        output("\u001b[?1049h")
        assertEquals(0, view.topRow)
    }

    @Test
    fun `clearing the Scrollback leaves nothing to be scrolled into`() {
        scrolledBack()
        output("\u001b[3J")
        assertEquals(0, view.topRow)
    }

    @Test
    fun `output keeps a scrolled-back view and a selection on their text`() {
        scrolledBack()
        view.selection.selectWord(emulator, CellMetrics(10f, 20, 0), view.topRow, androidx.compose.ui.geometry.Offset(5f, 10f))
        val text = view.selection.selectedText(emulator)
        output("more\r\nand more\r\n")
        assertEquals(-22, view.topRow)
        assertEquals(text, view.selection.selectedText(emulator))
        output("\u001b[3J")
        assertEquals("its rows are gone", null, view.selection.selection)
    }
}
