package xyz.frentzel.caret.feature.keys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.PuttyKeyFixtures
import xyz.frentzel.caret.ssh.publicKeyLineOf
import xyz.frentzel.caret.testing.testBackend

class KeyImportErrorTest {

    @Test
    fun `a wrong passphrase says what to do and keeps sshj's wording`() {
        val ppk = PuttyKeyFixtures.ppk(PuttyKeyFixtures.rsaKeyPair(), version = 2, passphrase = "right")

        val failure = assertThrows(Exception::class.java) { testBackend.keyFormats.publicKeyLineOf(ppk, "wrong") }

        val message = keyImportErrorMessage(failure)
        assertTrue(message, message.startsWith("Wrong Passphrase"))
        assertTrue(message, message.endsWith("[${failure.message}]"))
    }

    @Test
    fun `text that is not a key file says so`() {
        val failure = assertThrows(Exception::class.java) { testBackend.keyFormats.publicKeyLineOf("hello", null) }

        val message = keyImportErrorMessage(failure)
        assertTrue(message, message.startsWith("That isn't a Private Key File"))
        assertTrue(message, message.endsWith("[${failure.message}]"))
    }

    @Test
    fun `anything else passes through untouched`() {
        assertEquals("disk on fire", keyImportErrorMessage(RuntimeException("disk on fire")))
        assertEquals("Could not store the Key", keyImportErrorMessage(RuntimeException()))
    }
}
