package xyz.frentzel.caret.ssh

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.OpenSshServer
import xyz.frentzel.caret.testing.newEcKeyPair
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** Taking the forwarded Keys back from the real OpenSSH, which ends a connection over a malformed refusal. */
@RunWith(Parameterized::class)
class OpenSshStopForwardingTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val sshd = OpenSshServer(forceCommand = false, allowAgent = true)

    @get:Rule
    val dir = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val disconnects = CopyOnWriteArrayList<Boolean>()
    private val connection by lazy { SshConnection(scope, FakeContext(dir.root), backend, { disconnects += it }, {}) }

    @After
    fun tearDown() {
        connection.disconnect()
        trust.close()
        scope.cancel()
    }

    private fun screenText() = runBlocking(Dispatchers.Main) { connection.emulator.screen.transcriptText }

    /** Asks the server for the agent's Keys, with a program of its own each time. */
    private fun list(round: Int) {
        runBlocking(Dispatchers.Main) { "$round\n".encodeToByteArray().let { connection.write(it, 0, it.size) } }
        waitFor(message = "no answer to $round: ${screenText()}") { "done $round" in screenText() }
    }

    @Test
    fun `ssh-add finds the Key, then none, and the Session goes on`() = runBlocking {
        val login = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "caret-test")
        val script = File(sshd.dir, "list.sh")
        script.writeText("stty -echo\nwhile read n; do ssh-add -l 2>&1; echo \"done ${"$"}n\"; done\n")
        sshd.authorize("command=\"sh ${script.path}\" ${login.publicKeyLine}")
        val forwarded = newEcKeyPair()
        connection.connect(
            "127.0.0.1", sshd.port, sshd.user, AuthMethod.PrivateKey(login.privateKeyPem, null),
            verifierIn(dir.root, gate), cols = 200, rows = 24,
            agentKeys = listOf(AgentKey(forwarded.private, forwarded.public, "phone key")),
        )
        withContext(Dispatchers.IO) {
            list(1)
            assertTrue(screenText(), "phone key" in screenText())
            connection.stopForwarding()
            (2..4).forEach(::list)
        }
        assertEquals(screenText(), 1, Regex("phone key").findAll(screenText()).count())
        assertEquals(emptyList<Boolean>(), disconnects.toList())
    }
}
