package xyz.frentzel.caret.ssh.fido

import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.sign.verifySshSignature
import xyz.frentzel.caret.ssh.wire.SshWireReader

class FidoSignerTest {
    private val authenticator = SoftwareAuthenticator()
    private val gate = SecurityKeyGate(5_000)
    private var screen: SecurityKeyScreen? = null

    @After
    fun tearDown() {
        screen?.close()
    }

    private fun serve(vararg pins: String, key: Authenticator? = authenticator) {
        screen = SecurityKeyScreen(gate, key, pins.toList())
    }

    /** The parts of an OpenSSH sk signature blob. */
    private class Signed(val flags: Int, val counter: Long, val signature: ByteArray, val verifies: Boolean)

    private fun sign(credential: SoftwareAuthenticator.Credential, flags: Int = credential.defaultFlags()): Signed {
        val key = credential.skKey(flags)
        val data = "data".toByteArray()
        val blob = FidoSigner(gate, "laptop key", this, key).sign(credential.type, data)
        val reader = SshWireReader(blob)
        assertEquals(credential.type, reader.utf8())
        val signature = reader.string()
        return Signed(reader.byte(), reader.uint32(), signature, verifySshSignature(key.publicKey, data, blob))
    }

    private fun failure(block: () -> Unit): Throwable = runCatching(block).exceptionOrNull() ?: error("no failure")

    @Test
    fun `a touch-only key signs without a PIN and reports the key's flags and counter`() {
        serve()
        val credential = authenticator.create(SK_ED25519)
        val first = sign(credential)
        val second = sign(credential)
        assertEquals(0x01, first.flags)
        assertEquals(1L, first.counter)
        assertEquals(2L, second.counter)
        assertEquals(64, first.signature.size)
        assertTrue(first.verifies && second.verifies)
        assertTrue(screen!!.prompts.none { it is SecurityKeyPrompt.Pin })
        assertEquals("each operation closes its connection", 2, authenticator.closes.get())
    }

    @Test
    fun `an ECDSA key's DER signature becomes SSH's two mpints, and verifies`() {
        serve()
        val data = sign(authenticator.create(SK_ECDSA))
        val reader = SshWireReader(data.signature)
        reader.mpint()
        reader.mpint()
        reader.requireEnd()
        assertTrue(data.verifies)
    }

    @Test
    fun `a verify-required key asks for the PIN, and a wrong one is asked again with the retries left`() {
        serve("000000", "123456")
        val credential = authenticator.create(SK_ED25519, uvRequired = true)
        val data = sign(credential)
        assertEquals(0x05, data.flags)
        val pins = screen!!.prompts.filterIsInstance<SecurityKeyPrompt.Pin>()
        assertEquals(listOf(null to false, 7 to true), pins.map { it.retries to it.wrong })
    }

    @Test
    fun `a resident key that hides without the PIN gets one asked for and is retried`() {
        serve("123456")
        val credential = authenticator.create(SK_ED25519, resident = true, uvRequired = true)
        val data = sign(credential)
        assertEquals(0x05, data.flags)
        assertEquals(1, authenticator.assertions.get())
    }

    @Test
    fun `a key that isn't on this security key says so`() {
        serve()
        val other = SoftwareAuthenticator().create(SK_ED25519)
        val e = failure { sign(other) }
        assertEquals("This Key isn't on that Security Key. Is it the right YubiKey?", e.message)
    }

    @Test
    fun `a blocked PIN fails without asking again`() {
        serve("123456")
        authenticator.retries = 0
        val e = failure { sign(authenticator.create(SK_ED25519, uvRequired = true)) }
        assertTrue(e.message, e is SecurityKeyFailed && e.message!!.contains("blocked"))
        assertEquals(1, screen!!.prompts.count { it is SecurityKeyPrompt.Pin })
    }

    @Test
    fun `a key without a PIN can't sign for a verify-required key`() {
        serve("123456")
        authenticator.pin = null
        val e = failure { sign(authenticator.create(SK_ED25519, uvRequired = true)) }
        assertTrue(e.message, e.message!!.contains("no PIN set"))
    }

    @Test
    fun `cancelling the PIN prompt refuses the signature`() {
        serve()
        val e = failure { sign(authenticator.create(SK_ED25519, uvRequired = true)) }
        assertEquals(SecurityKeyRefusal.CANCELLED, (e as SecurityKeyRefused).reason)
    }

    @Test
    fun `with no screen the signer refuses at once`() {
        val e = failure { sign(authenticator.create(SK_ED25519)) }
        assertEquals(SecurityKeyRefusal.NO_SCREEN, (e as SecurityKeyRefused).reason)
    }

    @Test
    fun `no key connected in time is a timeout`() {
        val quick = SecurityKeyGate(200)
        val screen = SecurityKeyScreen(quick, authenticator = null)
        try {
            val e = failure { authenticator.create(SK_ED25519).let { FidoSigner(quick, "k", this, it.skKey()).sign(it.type, byteArrayOf(1)) } }
            assertEquals(SecurityKeyRefusal.TIMED_OUT, (e as SecurityKeyRefused).reason)
        } finally {
            screen.close()
        }
    }

    @Test
    fun `cancelling while the key waits for a touch aborts the signature`() {
        serve()
        authenticator.waitForTouch = true
        val credential = authenticator.create(SK_ED25519)
        var result: Throwable? = null
        val signing = thread { result = runCatching { sign(credential) }.exceptionOrNull() }
        xyz.frentzel.caret.testing.waitFor(message = "never asked for a touch") {
            gate.prompt.value is SecurityKeyPrompt.Touch
        }
        gate.cancel(this)
        signing.join(5_000)
        assertEquals(SecurityKeyRefusal.CANCELLED, (result as SecurityKeyRefused).reason)
        assertEquals(1, authenticator.closes.get())
    }

    @Test
    fun `authenticator data too short to hold flags and a counter is refused`() {
        val e = failure { signatureData(Assertion(ByteArray(36), ByteArray(64))) }
        assertTrue(e is SecurityKeyFailed)
    }
}
