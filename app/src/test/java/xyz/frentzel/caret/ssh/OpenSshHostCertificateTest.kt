package xyz.frentzel.caret.ssh

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.OpenSshServer
import xyz.frentzel.caret.testing.verifierIn

/**
 * A server with a Host Certificate, against the real OpenSSH. Caret has no way to trust a CA, so it
 * does what `ssh` does without one: the Certificate counts for nothing, and the Host Key in it is
 * trusted on first use like any other.
 */
@RunWith(Parameterized::class)
class OpenSshHostCertificateTest(backendName: String) : EachBackend(backendName) {
    @get:Rule val sshd = OpenSshServer()
    @get:Rule val sntrup = OpenSshServer(extraConfig = "KexAlgorithms sntrup761x25519-sha512@openssh.com")
    @get:Rule val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "caret-test")
    private val knownHosts get() = File(dir.root, "known_hosts")

    /** What the user was asked, saying yes each time. */
    private fun connect(server: OpenSshServer = sshd): List<HostVerificationRequest> {
        val verifier = verifierIn(dir.root, gate)
        return HostKeyAnswerer(gate).use { answerer ->
            backend.newClient().use { ssh ->
                connectAndAuthenticate(
                    ssh, "127.0.0.1", server.port, server.user, AuthMethod.PrivateKey(key.privateKeyPem, null),
                    verifier, SignTarget(Any(), "test"), backend.keyFormats,
                )
                assertTrue(ssh.isAuthenticated)
            }
            verifier.cancel()
            answerer.seen.toList()
        }
    }

    @Test
    fun `the Host Key is asked about, not the Certificate, and a renewed Certificate isn't a changed server`() {
        sshd.authorize(key.publicKeyLine)
        sshd.certifyHost("-n", "127.0.0.1", "-z", "1")
        val asked = connect().single()
        assertEquals("the one ssh-keygen -l prints", sshd.hostKeyFingerprint(), asked.fingerprint)
        assertEquals("ssh-ed25519", asked.keyType)
        assertEquals(listOf("ssh-ed25519"), listKnownHosts(knownHosts).map { it.keyType })

        sshd.certifyHost("-n", "127.0.0.1", "-z", "2")
        assertEquals(emptyList<HostVerificationRequest>(), connect())
    }

    @Test
    fun `a Certificate Caret trusted before is the Host Key in it, so a renewal goes unasked`() {
        sshd.authorize(key.publicKeyLine)
        sshd.certifyHost("-n", "127.0.0.1", "-z", "1")
        val old = File(sshd.dir, "host_key-cert.pub").readText().split(" ").take(2).joinToString(" ")
        knownHosts.writeText("[127.0.0.1]:${sshd.port} $old\n")
        sshd.certifyHost("-n", "127.0.0.1", "-z", "2")
        assertEquals(emptyList<HostVerificationRequest>(), connect())
    }

    @Test
    fun `a Certificate for another name doesn't stop the connection`() {
        skipOn("mina", MINA_WRONG_HOST_KEY)
        sshd.authorize(key.publicKeyLine)
        sshd.certifyHost("-n", "db.example.org")
        assertEquals(sshd.hostKeyFingerprint(), connect().single().fingerprint)
    }

    @Test
    fun `a Certificate that is out of date doesn't stop the connection`() {
        skipOn("mina", MINA_WRONG_HOST_KEY)
        sshd.authorize(key.publicKeyLine)
        sshd.certifyHost("-n", "127.0.0.1", "-V", "20200101:20200102")
        assertEquals(sshd.hostKeyFingerprint(), connect().single().fingerprint)
    }

    @Test
    fun `Caret's own sntrup761 exchange takes a Certificate too`() {
        skipOn("mina", MINA_WRONG_HOST_KEY)
        sntrup.authorize(key.publicKeyLine)
        sntrup.certifyHost("-n", "db.example.org")
        assertEquals(sntrup.hostKeyFingerprint(), connect(sntrup).single().fingerprint)
    }

    private companion object {
        /** `publickey-hostbound-v00@openssh.com`; sshd logs "packet contained wrong host key" and hangs up. */
        const val MINA_WRONG_HOST_KEY =
            "after ignoring an invalid Certificate, MINA's login names the plain Host Key, which sshd refuses; the backend that ships is sshj"
    }
}
