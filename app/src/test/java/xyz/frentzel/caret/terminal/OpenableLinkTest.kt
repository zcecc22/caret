package xyz.frentzel.caret.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenableLinkTest {
    private fun link(type: LinkType, text: String) = TerminalLink(type, text, 0, text.length - 1, 0)

    @Test
    fun `http and https open as written, in any case`() {
        assertEquals("https://example.com/a", link(LinkType.URL, "https://example.com/a").openableUri())
        assertEquals("HTTP://example.com", link(LinkType.URL, "HTTP://example.com").openableUri())
    }

    @Test
    fun `other schemes from terminal output are copy-only`() {
        listOf(
            "intent://scan/#Intent;scheme=zxing;end",
            "market://details?id=x",
            "file:///sdcard/x",
            "content://x/y",
            "someapp://transfer?to=me",
            "ftp://example.com",
        ).forEach { assertNull(it, link(LinkType.URL, it).openableUri()) }
    }

    @Test
    fun `an ip opens over http and a path never opens`() {
        assertEquals("http://10.0.0.1:8080", link(LinkType.IP, "10.0.0.1:8080").openableUri())
        assertNull(link(LinkType.PATH, "/etc/hosts").openableUri())
    }
}
