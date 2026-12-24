package xyz.frentzel.caret.ssh

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.port.SshTimings
import xyz.frentzel.caret.ssh.port.withTimings
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor
import kotlin.concurrent.thread

/** What the user reads about a Jump Host's own login: its approval, and why it failed. */
@RunWith(Parameterized::class)
class LiveServerJumpHostLoginTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val jump = TestSshServer()

    @get:Rule
    val secondJump = TestSshServer()

    @get:Rule
    val target = TestSshServer()

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)

    @After
    fun tearDown() = trust.close()

    @Test
    fun `a Key the Jump Host rejects is not reported as the target's Password`() {
        target.passwords["carol"] = "pw"
        val context = FakeContext(dir.root)
        val manager = SessionManager(context, gate, KeyboardInteractiveGate(), NoopSessionAlerts(context), backend)
        try {
            val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "k")
            val hop = ProxyHop("127.0.0.1", jump.port, "alice", AuthMethod.PrivateKey(key.privateKeyPem, null))
            val spec = ConnectionSpec(
                "127.0.0.1", target.port, "carol", AuthMethod.Password("pw"), hostId = null, proxyHops = listOf(hop),
            )
            val id = manager.openSession(spec).also { manager.beginConnectIfNeeded(it, 80, 24, 8, 16) }
            fun summary() = manager.summaries.value.first { it.id == id }
            waitFor(message = "never failed") { summary().status == SessionStatus.FAILED }
            assertEquals("Authentication failed: the server rejected that Username or Key.", summary().error)
        } finally {
            manager.disconnectAll()
        }
    }

    @Test
    fun `an approval for one Jump Host does not cover another port on the same address`() {
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "k")
        val publicKey = checkNotNull(parsePublicKeyLine(key.publicKeyLine))
        jump.authorizedKeys += publicKey
        secondJump.authorizedKeys += publicKey
        target.passwords["carol"] = "pw"
        val signatures = SignatureGate()
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val serving = java.util.concurrent.CountDownLatch(1)
        val screen = thread {
            runCatching {
                kotlinx.coroutines.runBlocking(scope.coroutineContext) {
                    serving.countDown()
                    signatures.serve { asked += it.subtitle; true }
                }
            }
        }
        serving.await()
        try {
            for (server in listOf(jump, jump, secondJump)) {
                val auth = AuthMethod.PrivateKey(
                    key.privateKeyPem, null, signApproval = SignApproval(signatures, "k", windowMs = 60_000),
                )
                val ssh = backend.newClient()
                fun connect() = connectChainAndAuthenticate(
                    backend, ssh, listOf(ProxyHop("127.0.0.1", server.port, "alice", auth)),
                    "127.0.0.1", target.port, "carol", AuthMethod.Password("pw"), verifierIn(dir.root, gate),
                )
                val resources = connect()
                ssh.close()
                resources.disconnect()
            }
            assertEquals(2, asked.size)
        } finally {
            (scope.coroutineContext[kotlinx.coroutines.Job])?.cancel()
            screen.join(2_000)
        }
    }
}
