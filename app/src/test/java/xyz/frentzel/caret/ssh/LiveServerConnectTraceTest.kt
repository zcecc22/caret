package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.Negotiated
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.ConnectStep.HOST_KEY
import xyz.frentzel.caret.ssh.ConnectStep.REACH
import xyz.frentzel.caret.ssh.ConnectStep.SECURE_CHANNEL
import xyz.frentzel.caret.ssh.ConnectStep.SHELL
import xyz.frentzel.caret.ssh.ConnectStep.SIGN_IN
import xyz.frentzel.caret.ssh.StepState.DONE
import xyz.frentzel.caret.ssh.StepState.FAILED
import xyz.frentzel.caret.ssh.StepState.NOT_REACHED
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Each way a connection fails lands on its own step of the [ConnectTrace]. */
@RunWith(Parameterized::class)
class LiveServerConnectTraceTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    /** Knows only algorithms the modern policy leaves out. */
    @get:Rule
    val oldServer = TestSshServer(
        keyExchange = listOf("ecdh-sha2-nistp256"),
        ciphers = listOf("aes128-ctr"),
        macs = listOf("hmac-sha2-256"),
    )

    private val gate = HostVerificationGate()
    @Volatile private var trustHostKeys = true
    private val trust = HostKeyAnswerer(gate) { trustHostKeys }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        trust.close()
        scope.cancel()
    }

    /** Connects and returns the trace, whether or not the attempt succeeded. */
    private fun trace(
        host: String = "127.0.0.1",
        port: Int = server.port,
        password: String = "hunter2",
        hops: List<ProxyHop> = emptyList(),
        policy: CryptoPolicy = CryptoPolicy.MODERN,
        onConnected: (SshConnection) -> Unit = {},
    ): ConnectTrace {
        server.passwords["alice"] = "hunter2"
        oldServer.passwords["alice"] = "hunter2"
        val connection = SshConnection(scope, FakeContext(dir.root), backend)
        try {
            runBlocking {
                runCatching {
                    connection.connect(
                        host, port, "alice", AuthMethod.Password(password), verifierIn(dir.root, gate), 80, 24,
                        hops = hops, policy = policy,
                    )
                    onConnected(connection)
                }
            }
            return checkNotNull(connection.connectTrace) { "no trace recorded" }
        } finally {
            connection.disconnect()
        }
    }

    private fun steps(vararg states: StepState) = ConnectStep.entries.zip(states.toList()).toMap()

    @Test
    fun `a session that opens has every step done`() {
        assertEquals(steps(DONE, DONE, DONE, DONE, DONE), trace().target!!.steps)
    }

    @Test
    fun `a refused port fails at reaching the server`() {
        val closed = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        assertEquals(steps(FAILED, NOT_REACHED, NOT_REACHED, NOT_REACHED, NOT_REACHED), trace(port = closed).target!!.steps)
    }

    @Test
    fun `a name that doesn't resolve fails at reaching the server`() {
        assertEquals(steps(FAILED, NOT_REACHED, NOT_REACHED, NOT_REACHED, NOT_REACHED), trace(host = "caret-test.invalid").target!!.steps)
    }

    @Test
    fun `something that isn't an SSH server fails at the secure channel`() {
        val notSsh = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    notSsh.accept().use { it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()) }
                }
            }
        }
        try {
            assertEquals(steps(DONE, FAILED, NOT_REACHED, NOT_REACHED, NOT_REACHED), trace(port = notSsh.localPort).target!!.steps)
        } finally {
            notSsh.close()
        }
    }

    @Test
    fun `a server with no algorithm in common fails at the secure channel`() {
        assertEquals(steps(DONE, FAILED, NOT_REACHED, NOT_REACHED, NOT_REACHED), trace(port = oldServer.port).target!!.steps)
    }

    @Test
    fun `the server's legacy setting reaches it, and the session reports what it negotiated`() {
        var negotiated: Negotiated? = null
        val trace = trace(port = oldServer.port, policy = CryptoPolicy.LEGACY, onConnected = { negotiated = it.negotiated })
        assertEquals(steps(DONE, DONE, DONE, DONE, DONE), trace.target!!.steps)
        assertEquals("ecdh-sha2-nistp256", negotiated?.kex)
    }

    @Test
    fun `each jump host uses its own setting`() {
        val modernHop = ProxyHop("127.0.0.1", oldServer.port, "alice", AuthMethod.Password("hunter2"))
        assertEquals(steps(DONE, FAILED, NOT_REACHED, NOT_REACHED), trace(hops = listOf(modernHop)).hops.first().steps)

        val legacyHop = modernHop.copy(policy = CryptoPolicy.LEGACY)
        var negotiated: Negotiated? = null
        val trace = trace(hops = listOf(legacyHop), onConnected = { negotiated = it.negotiated })
        assertEquals(steps(DONE, DONE, DONE, DONE, DONE), trace.target!!.steps)
        // The target, reached through the legacy hop, still negotiates its own modern exchange.
        assertEquals(true, negotiated?.postQuantum)
    }

    @Test
    fun `a refused host key fails at the host key`() {
        trustHostKeys = false
        assertEquals(steps(DONE, DONE, FAILED, NOT_REACHED, NOT_REACHED), trace().target!!.steps)
    }

    @Test
    fun `a rejected password fails at signing in`() {
        assertEquals(steps(DONE, DONE, DONE, FAILED, NOT_REACHED), trace(password = "wrong").target!!.steps)
    }

    @Test
    fun `a refused shell fails at opening the shell`() {
        skipOn("mina", "MINA's client doesn't fail opening a shell the server refuses, even with REQUEST_SHELL_REPLY: the channel opens and then closes")
        server.allowShell = false
        assertEquals(steps(DONE, DONE, DONE, DONE, FAILED), trace().target!!.steps)
    }

    @Test
    fun `a jump host that rejects the login is the hop that failed`() {
        val hop = ProxyHop("127.0.0.1", server.port, "alice", AuthMethod.Password("wrong"))
        val trace = trace(hops = listOf(hop))
        assertEquals(2, trace.hops.size)
        val jump = trace.hops.first()
        assertEquals(false, jump.isTarget)
        // A jump host has no shell step.
        assertEquals(steps(DONE, DONE, DONE, FAILED), jump.steps)
        assertEquals(steps(NOT_REACHED, NOT_REACHED, NOT_REACHED, NOT_REACHED, NOT_REACHED), trace.target!!.steps)
    }

    @Test
    fun `through a jump host, both hops are done`() {
        val hop = ProxyHop("127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"))
        val trace = trace(hops = listOf(hop))
        assertEquals(steps(DONE, DONE, DONE, DONE), trace.hops.first().steps)
        assertEquals(steps(DONE, DONE, DONE, DONE, DONE), trace.target!!.steps)
    }
}
