package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.SshNegotiationFailed
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.negotiateAndRun

/**
 * The algorithm policy against MINA's server, a second implementation of every algorithm: the
 * post-quantum hybrids work end to end, and a server that knows only older algorithms is refused
 * under [CryptoPolicy.MODERN] and reached under [CryptoPolicy.LEGACY]. OpenSshCryptoTest does the
 * same against the real OpenSSH.
 */
@RunWith(Parameterized::class)
class LiveServerCryptoTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val dir = TemporaryFolder()

    @get:Rule
    val sntrupServer = TestSshServer(keyExchange = listOf("sntrup761x25519-sha512@openssh.com"))

    @get:Rule
    val mlkemServer = TestSshServer(keyExchange = listOf("mlkem768x25519-sha256"))

    @get:Rule
    val oldServer = TestSshServer(
        keyExchange = listOf("ecdh-sha2-nistp256", "diffie-hellman-group14-sha256"),
        ciphers = listOf("aes128-ctr", "aes128-cbc"),
        macs = listOf("hmac-sha2-256"),
    )

    @get:Rule
    val ancientServer = TestSshServer(keyExchange = listOf("diffie-hellman-group1-sha1"))

    private val password = AuthMethod.Password("hunter2")

    private fun run(server: TestSshServer, policy: CryptoPolicy = CryptoPolicy.MODERN) =
        negotiateAndRun(backend, dir.root, server.port, "alice", password, policy)

    private fun TestSshServer.withAlice() = apply { passwords["alice"] = "hunter2" }

    @Test
    fun `sntrup761 with X25519 works end to end and counts as post-quantum`() {
        val negotiated = run(sntrupServer.withAlice())
        assertEquals("sntrup761x25519-sha512@openssh.com", negotiated.kex)
        assertTrue(negotiated.postQuantum)
    }

    @Test
    fun `ML-KEM with X25519 works end to end and counts as post-quantum`() {
        val negotiated = run(mlkemServer.withAlice())
        assertEquals("mlkem768x25519-sha256", negotiated.kex)
        assertTrue(negotiated.postQuantum)
    }

    @Test
    fun `an AEAD cipher reports no separate MAC`() {
        val negotiated = run(sntrupServer.withAlice())
        assertEquals("chacha20-poly1305@openssh.com", negotiated.cipher)
        assertNull(negotiated.mac)
    }

    @Test
    fun `a server with only older algorithms is refused by the modern policy`() {
        oldServer.withAlice()
        val failure = assertThrows(SshNegotiationFailed::class.java) { run(oldServer) }
        assertTrue(failure.legacyHelps)
    }

    @Test
    fun `a server too old even for the legacy policy doesn't point at it`() {
        ancientServer.withAlice()
        for (policy in CryptoPolicy.entries) {
            val failure = assertThrows(SshNegotiationFailed::class.java) { run(ancientServer, policy) }
            assertFalse("$policy", failure.legacyHelps)
        }
    }

    @Test
    fun `the legacy policy reaches it, and reports the classical exchange`() {
        val negotiated = run(oldServer.withAlice(), CryptoPolicy.LEGACY)
        assertEquals("ecdh-sha2-nistp256", negotiated.kex)
        assertEquals("hmac-sha2-256", negotiated.mac)
        assertFalse(negotiated.postQuantum)
    }

    @Test
    fun `the legacy policy still prefers the post-quantum hybrids`() {
        val negotiated = run(sntrupServer.withAlice(), CryptoPolicy.LEGACY)
        assertTrue(negotiated.postQuantum)
    }
}
