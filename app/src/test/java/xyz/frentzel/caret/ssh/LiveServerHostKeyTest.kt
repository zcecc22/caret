package xyz.frentzel.caret.ssh

import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.ssh.port.SshHostKeyRejected
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import java.io.File

/** Trust on first use and the changed-key block, against a server whose host key the test controls. */
@RunWith(Parameterized::class)
class LiveServerHostKeyTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val knownHosts get() = File(dir.root, "known_hosts")

    /** Connects once with the user answering [decide]; returns what they were asked and whether it worked. */
    private fun attempt(decide: (HostVerificationRequest) -> Boolean): Pair<List<HostVerificationRequest>, Throwable?> {
        server.passwords["alice"] = "hunter2"
        val ssh = backend.newClient()
        val verifier = verifierIn(dir.root, gate)
        return HostKeyAnswerer(gate, decide).use { answerer ->
            val error = runCatching {
                connectAndAuthenticate(
                    ssh, "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
                    verifier, SignTarget(Any(), "test"), backend.keyFormats,
                )
            }.exceptionOrNull()
            verifier.cancel()
            runCatching { ssh.close() }
            answerer.seen.toList() to error
        }
    }

    @Test
    fun `first contact asks once, shows the real fingerprint, and remembers the answer`() {
        val (asked, error) = attempt { true }
        assertEquals(null, error)
        assertEquals(1, asked.size)
        assertFalse(asked[0].isMismatch)
        assertEquals(sha256Fingerprint(server.hostKey.public), asked[0].fingerprint)
        assertTrue(knownHosts.readText().contains("[127.0.0.1]:${server.port}"))

        val (askedAgain, errorAgain) = attempt { error("must not ask for a trusted key") }
        assertEquals(null, errorAgain)
        assertEquals(emptyList<HostVerificationRequest>(), askedAgain)
    }

    @Test
    fun `refusing an unknown key fails the connection and trusts nothing`() {
        val (asked, error) = attempt { false }
        assertEquals(1, asked.size)
        assertTrue("$error", error is SshHostKeyRejected)
        assertFalse(knownHosts.exists() && knownHosts.readText().isNotBlank())
    }

    @Test
    fun `a changed key is flagged, blocked when refused, and replaces the old key when accepted`() {
        attempt { true }
        val oldLine = knownHosts.readText()
        val oldFingerprint = sha256Fingerprint(server.hostKey.public)
        server.rotateHostKey()

        val (asked, error) = attempt { false }
        assertEquals(1, asked.size)
        assertTrue(asked[0].isMismatch)
        assertEquals(sha256Fingerprint(server.hostKey.public), asked[0].fingerprint)
        // The dialog can show what was trusted before, beside what is presented now.
        assertEquals(listOf(oldFingerprint), asked[0].previousFingerprints)
        assertTrue("$error", error is SshHostKeyRejected)
        assertEquals(oldLine, knownHosts.readText())

        val (askedAgain, errorAgain) = attempt { true }
        assertTrue(askedAgain.single().isMismatch)
        assertEquals(null, errorAgain)
        val rows = listKnownHosts(knownHosts)
        assertEquals(listOf(sha256Fingerprint(server.hostKey.public)), rows.map { it.fingerprint })
    }

    @Test
    fun `a closed attempt cancels its pending dialog as a refusal`() {
        server.passwords["alice"] = "hunter2"
        val verifier = verifierIn(dir.root, gate)
        val ssh = backend.newClient()
        val worker = Thread {
            runCatching {
                connectAndAuthenticate(
                    ssh, "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
                    verifier, SignTarget(Any(), "test"), backend.keyFormats,
                )
            }
        }
        worker.start()
        xyz.frentzel.caret.testing.waitFor(message = "no dialog raised") { gate.pending.value.isNotEmpty() }
        verifier.cancel()
        worker.join(5_000)
        assertFalse(worker.isAlive)
        assertFalse(ssh.isAuthenticated)
        assertTrue(gate.pending.value.isEmpty())
        runCatching { ssh.close() }
    }
}
