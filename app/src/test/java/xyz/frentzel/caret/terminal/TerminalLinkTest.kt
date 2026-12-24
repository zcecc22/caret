package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

class TerminalLinkTest {
    private fun screen(text: String, columns: Int = 20): TerminalEmulator =
        TerminalEmulator(NoopTerminalOutput(), columns, 6, 0, 0, 100, NoopTerminalClient()).apply {
            append(text.toByteArray(), text.toByteArray().size)
        }

    @Test
    fun `a URL that wrapped opens whole, from any of its rows`() {
        val url = "https://example.com/a/long/path?with=query"
        val emulator = screen("see $url now")
        for ((row, col) in listOf(0 to 4, 1 to 0, 1 to 19, 2 to 5)) {
            assertEquals("tapped $row,$col", url, linkAt(emulator, row, col)?.text)
        }
        assertNull(linkAt(emulator, 0, 1))
        assertNull(linkAt(emulator, 2, 7))
    }

    @Test
    fun `a line break the program wrote still ends a link`() {
        val emulator = screen("https://a.example/xx\r\nnext")
        assertEquals("https://a.example/xx", linkAt(emulator, 0, 3)?.text)
        assertNull(linkAt(emulator, 1, 1))
    }

    @Test
    fun `a link after wide characters is found under the finger`() {
        val emulator = screen("你好 http://b.example", columns = 40)
        assertEquals("http://b.example", linkAt(emulator, 0, 5)?.text)
        assertNull(linkAt(emulator, 0, 4))
    }

    @Test
    fun `the sentence's punctuation isn't part of the link`() {
        assertEquals("https://a.example/x", trimLink("https://a.example/x."))
        assertEquals("https://a.example/x", trimLink("https://a.example/x),"))
        assertEquals("https://en.wikipedia.org/wiki/Caret_(computing)", trimLink("https://en.wikipedia.org/wiki/Caret_(computing)"))
        assertEquals("https://a.example/?q=1", trimLink("https://a.example/?q=1"))
        assertEquals("/etc/hosts", trimLink("/etc/hosts:"))
    }
}
