package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.OpenSshServer
import xyz.frentzel.caret.testing.negotiateAndRun
import xyz.frentzel.caret.testing.withoutSunJce

/**
 * Post-quantum key exchange against the real OpenSSH: ML-KEM (its default from 9.9), and sntrup761
 * (its default from 9.0 to 9.8, still what most servers run), both end to end. Skipped where no
 * `sshd` is installed; CI installs it.
 */
@RunWith(Parameterized::class)
class OpenSshCryptoTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val dir = TemporaryFolder()

    @get:Rule
    val sshd = OpenSshServer()

    @get:Rule
    val oldSshd = OpenSshServer(extraConfig = "KexAlgorithms sntrup761x25519-sha512,sntrup761x25519-sha512@openssh.com,curve25519-sha256")

    private val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "caret-test")
    private val auth = AuthMethod.PrivateKey(key.privateKeyPem, null)

    private fun negotiate(server: OpenSshServer) = negotiateAndRun(backend, dir.root, server.port, server.user, auth).also {
        assertTrue(it.postQuantum)
    }

    @Test
    fun `OpenSSH's default negotiates ML-KEM with X25519`() {
        sshd.authorize(key.publicKeyLine)
        assertEquals("mlkem768x25519-sha256", negotiate(sshd).kex)
    }

    @Test
    fun `ML-KEM works on Bouncy Castle's implementation, the one a phone uses`() {
        skipOn("mina", "MINA picks its own ML-KEM provider; the backend that ships is sshj")
        sshd.authorize(key.publicKeyLine)
        assertEquals("mlkem768x25519-sha256", withoutSunJce { negotiate(sshd) }.kex)
    }

    @Test
    fun `an OpenSSH 9 server's sntrup761 with X25519 is negotiated`() {
        oldSshd.authorize(key.publicKeyLine)
        assertEquals("sntrup761x25519-sha512", negotiate(oldSshd).kex)
    }
}
