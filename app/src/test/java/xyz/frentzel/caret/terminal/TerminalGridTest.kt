package xyz.frentzel.caret.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalGridTest {
    @Test
    fun `whole cells only, by the real advance`() {
        // 1080 px at a 20.5 px advance is 52.68 cells: 52, where a truncated 20 px would claim 54.
        assertEquals(TerminalGrid(52, 40), terminalGrid(1080, 1999, 20.5f, 49))
    }

    @Test
    fun `never fewer than one cell`() {
        assertEquals(TerminalGrid(1, 1), terminalGrid(0, 0, 20f, 40))
        assertEquals(TerminalGrid(1, 1), terminalGrid(10, -5, 20f, 40))
    }
}
