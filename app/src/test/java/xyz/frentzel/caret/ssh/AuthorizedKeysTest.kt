package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.core.net.httpsUrl
import xyz.frentzel.caret.testing.SampleData

/** What may replace a server's `authorized_keys`, and what the review shows of it. */
class AuthorizedKeysTest {
    @Test
    fun `every Key is listed, with its options and comment`() {
        val options = """from="10.0.0.0/8, x",command="echo \"hi there\"",no-pty"""
        val file = AuthorizedKeys.parse("# mine\r\n\r\n${SampleData.ED25519} vincent laptop\r\n$options ${SampleData.ECDSA} ci\n${SampleData.SK_ED25519}\n\n\n")
        assertEquals(listOf(null, options, null), file.keys.map { it.options })
        assertEquals(listOf("vincent laptop", "ci", null), file.keys.map { it.comment })
        assertEquals(SampleData.ED25519_FINGERPRINT, file.keys[0].key.sha256Fingerprint)
        assertEquals("# mine\n\n${SampleData.ED25519} vincent laptop\n$options ${SampleData.ECDSA} ci\n${SampleData.SK_ED25519}\n", file.text)
    }

    @Test
    fun `anything else is refused whole`() {
        fun refusal(text: String) = runCatching { AuthorizedKeys.parse(text) }.exceptionOrNull()?.message.orEmpty()
        assertEquals("There are no Public Keys in it.", refusal(""))
        assertEquals("There are no Public Keys in it.", refusal("# nothing yet\n"))
        listOf("<!DOCTYPE html>", "ssh-ed25519 AAAA", "command=\"unclosed ${SampleData.ECDSA}", "a b ${SampleData.ECDSA}", "x\u0000 ${SampleData.ECDSA}",
            // sshd ends the options at a space or tab only, so it reads no Key here.
            "no-pty\u2003${SampleData.ECDSA}", "no-pty \u00A0${SampleData.ECDSA}")
            .forEach { assertTrue(it, refusal("${SampleData.ED25519}\n$it\n").startsWith("Line 2 is not a Public Key")) }
        assertTrue(refusal((SampleData.ED25519 + "\n").repeat(201)).startsWith("There are more than"))
    }

    @Test
    fun `only a whole https address is fetched`() {
        assertEquals("example.com", httpsUrl(" https://example.com/keys/me.keys ")!!.host)
        listOf("http://example.com/k", "example.com/k", "https://", "file:///etc/passwd", "https:/x", "").forEach { assertNull(it, httpsUrl(it)) }
    }
}
