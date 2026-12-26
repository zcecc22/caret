package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

class TerminalSearchTest {
    private fun rows(vararg text: String) = text.map { BufferRow(it, wraps = false) }

    private fun view(columns: Int = 20, rows: Int = 4, scrollback: Int = 100) = TerminalViewState().apply {
        show(TerminalEmulator(NoopTerminalOutput(), columns, rows, 0, 0, scrollback, NoopTerminalClient()))
    }

    private fun TerminalViewState.print(text: String) {
        val bytes = text.replace("\n", "\r\n").toByteArray()
        emulator!!.append(bytes, bytes.size)
        followOutput()
    }

    private fun TerminalViewState.find(query: String) = runBlocking {
        search.show()
        search.query = query
        search.refresh(this@find)
        search.matches
    }

    /** The text on the screen or in the scrollback at [match], read back through the engine. */
    private fun TerminalViewState.textAt(match: TerminalMatch) =
        emulator!!.getSelectedText(match.startCol, match.startRow - absoluteTop, match.endCol - 1, match.endRow - absoluteTop)

    @Test
    fun `matches are case-insensitive and multiple per row are all found`() {
        assertEquals(
            listOf(TerminalMatch(0, 0, 0, 5), TerminalMatch(1, 0, 1, 5), TerminalMatch(1, 12, 1, 17)),
            findMatches(rows("Hello World", "hello there HELLO", "nothing here"), "hello"),
        )
    }

    @Test
    fun `empty query matches nothing`() {
        assertEquals(emptyList<TerminalMatch>(), findMatches(rows("anything"), ""))
    }

    @Test
    fun `a match after wide characters is highlighted in their columns`() {
        assertEquals(listOf(TerminalMatch(0, 5, 0, 7)), findMatches(rows("你好 ok"), "ok"))
    }

    @Test
    fun `text split by the screen's edge is found, as one match over two rows`() {
        val view = view(columns = 10)
        view.print("say: needles here")
        val match = view.find("needles").single()
        assertEquals(TerminalMatch(0, 5, 1, 2), match)
        assertEquals("needles", view.textAt(match))
    }

    @Test
    fun `output finds new matches and keeps the old ones on their text`() {
        val view = view()
        view.print("alpha 1\nbeta\ngamma\n")
        assertEquals(1, view.find("alpha").size)
        view.print("alpha 2\n" + "filler\n".repeat(30) + "alpha 3\n")
        val matches = view.find("alpha")
        assertEquals(3, matches.size)
        matches.forEach { assertEquals("alpha", view.textAt(it)) }
    }

    @Test
    fun `matches that left the scrollback are gone, and the rest still point at their text`() {
        val view = view(scrollback = 100)
        view.print((1..60).joinToString("") { "alpha $it\n" })
        assertEquals(60, view.find("alpha").size)
        view.print((61..160).joinToString("") { "alpha $it\n" })
        val matches = view.find("alpha")
        val kept = view.emulator!!.screen.activeTranscriptRows + view.emulator!!.mRows - 1
        assertEquals(kept, matches.size)
        matches.forEach { assertEquals("alpha", view.textAt(it)) }
    }

    @Test
    fun `scrolling to a match puts it on screen, and highlights follow the text`() {
        val view = view()
        view.print("alpha\n" + "filler\n".repeat(30))
        view.scrollTo(view.find("alpha").single())
        assertEquals(-view.emulator!!.screen.activeTranscriptRows, view.topRow)
        assertEquals(view.topRow, view.searchHighlights().single().startRow)
        view.print("more\nmore\n")
        assertEquals(view.topRow, view.searchHighlights().single().startRow)
    }

    @Test
    fun `a resize asks for a fresh search before highlighting again`() {
        val view = view(columns = 20)
        view.print("some words and alpha\n")
        view.find("alpha")
        view.emulator!!.resize(12, 4, 0, 0)
        assertTrue(view.searchHighlights().isEmpty())
        assertEquals("alpha", view.textAt(view.find("alpha").single()))
    }

    /** Hiding the keyboard adds rows, and rotating changes the columns: the text is the same. */
    @Test
    fun `a resize keeps the match the user went to`() {
        val view = view(columns = 20)
        view.print((1..30).joinToString("") { "line $it with alpha in\n" })
        assertEquals(30, view.find("alpha").size)
        view.search.index = 11
        val shown = view.textAround(view.search.matches[11])
        for ((columns, rows) in listOf(20 to 9, 20 to 3, 40 to 4, 12 to 6)) {
            view.emulator!!.resize(columns, rows, 0, 0)
            view.find("alpha")
            assertEquals("$columns x $rows", 11, view.search.index)
        }
        assertEquals("line 12 with alpha in", shown)
    }

    private fun TerminalViewState.textAround(match: TerminalMatch) =
        logicalLineAt(emulator!!, match.startRow - absoluteTop).text.trim()
}
