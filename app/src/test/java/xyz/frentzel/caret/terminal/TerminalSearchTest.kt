package xyz.frentzel.caret.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalSearchTest {

    @Test
    fun `matches are case-insensitive and multiple per row are all found`() {
        val rows = listOf("Hello World", "hello there HELLO", "nothing here")

        val matches = findMatches(rows, "hello")

        assertEquals(
            listOf(TerminalMatch(0, 0, 5), TerminalMatch(1, 0, 5), TerminalMatch(1, 12, 5)),
            matches,
        )
    }

    @Test
    fun `empty query matches nothing`() {
        assertEquals(emptyList<TerminalMatch>(), findMatches(listOf("anything"), ""))
    }
}
