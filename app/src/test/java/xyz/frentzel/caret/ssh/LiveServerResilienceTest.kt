package xyz.frentzel.caret.ssh

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.port.SshTimings
import xyz.frentzel.caret.ssh.port.withTimings
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.FaultyLink
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/**
 * The network failing under a session: a path that silently stops carrying packets (a NAT that
 * forgot the mapping, a phone that changed networks), a reset, and a server that never answers the
 * TCP handshake. Each case prints a `resilience` line with how long it took, for tools/bakeoff.sh.
 */
@RunWith(Parameterized::class)
class LiveServerResilienceTest(backendName: String) : EachBackend(backendName) {
    private val server = TestSshServer()
    private val link = FaultyLink { server.port }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(server).around(link)

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val manager by lazy {
        val context = FakeContext(dir.root)
        SessionManager(
            context, gate, KeyboardInteractiveGate(), NoopSessionAlerts(context),
            backend.withTimings(FAST),
        ).apply { reconnectInitialDelayMs = 20 }
    }

    @After
    fun tearDown() {
        manager.disconnectAll()
        trust.close()
    }

    private fun open(port: Int = link.port): Long {
        server.passwords["alice"] = "hunter2"
        val spec = ConnectionSpec("127.0.0.1", port, "alice", AuthMethod.Password("hunter2"), hostId = null)
        return manager.openSession(spec).also { manager.beginConnectIfNeeded(it, 80, 24, 8, 16) }
    }

    private fun summary(id: Long) = manager.summaries.value.first { it.id == id }

    private fun report(case: String, startedNs: Long) {
        println("resilience backend=$backendName case=$case ms=${(System.nanoTime() - startedNs) / 1_000_000}")
    }

    @Test
    fun `a path that silently stops carrying packets is noticed, and the session reconnects`() {
        val id = open()
        waitFor(message = "never connected") { summary(id).status == SessionStatus.CONNECTED }
        server.awaitShell()

        link.mode = FaultyLink.Mode.BLACKHOLE
        val started = System.nanoTime()
        // Three missed one-second keepalives, plus scheduling slack. Without a keepalive that
        // expects a reply, this waits for TCP to give up: many minutes.
        waitFor(timeoutMs = 10_000, message = "a dead path still showed as connected") {
            summary(id).status != SessionStatus.CONNECTED
        }
        report("blackhole-detect", started)

        link.mode = FaultyLink.Mode.PASS
        waitFor(timeoutMs = 10_000, message = "never reconnected once the path was back") {
            summary(id).status == SessionStatus.CONNECTED && server.shells.size == 2
        }
    }

    @Test
    fun `an idle healthy session stays connected through many keepalive periods`() {
        val id = open()
        waitFor(message = "never connected") { summary(id).status == SessionStatus.CONNECTED }
        server.awaitShell()
        assertStaysConnected { summary(id).status }
        assertEquals("reconnected while healthy", 1, server.shells.size)
    }

    @Test
    fun `a probe hears a live server and not a dead path`() {
        server.passwords["alice"] = "hunter2"
        backend.withTimings(FAST.copy(keepAliveIntervalSec = 60)).newClient().use { client ->
            client.connect("127.0.0.1", link.port, verifierIn(dir.root, gate))
            client.authPassword("alice", "hunter2")
            assertTrue("a live server didn't answer", client.probe(2_000))
            link.mode = FaultyLink.Mode.BLACKHOLE
            val started = System.nanoTime()
            assertFalse("a dead path answered", client.probe(1_000))
            report("probe-dead", started)
        }
    }

    @Test
    fun `a reset connection reconnects`() {
        val id = open()
        waitFor(message = "never connected") { summary(id).status == SessionStatus.CONNECTED }
        server.awaitShell()
        val started = System.nanoTime()
        link.reset()
        waitFor(timeoutMs = 10_000, message = "never reconnected after a reset") {
            summary(id).status == SessionStatus.CONNECTED && server.shells.size == 2
        }
        report("reset-reconnect", started)
    }

    @Test
    fun `while reconnecting it says why, and Retry Now doesn't wait for the next try`() {
        manager.reconnectInitialDelayMs = 60_000
        val id = open()
        waitFor(message = "never connected") { summary(id).status == SessionStatus.CONNECTED }
        server.awaitShell()
        link.reset()
        waitFor(timeoutMs = 10_000, message = "the drop wasn't noticed") { summary(id).waitingToRetry }
        assertEquals(SessionStatus.RECONNECTING, summary(id).status)
        assertEquals("Connection lost.", summary(id).error)

        // Nobody there: it says so and goes on waiting.
        val spec = ConnectionSpec("127.0.0.1", link.port, "alice", AuthMethod.Password("hunter2"), hostId = null)
        manager.reconnectNow(id, spec.copy(port = java.net.ServerSocket(0).use { it.localPort }))
        waitFor(timeoutMs = 10_000, message = "the failed try didn't go back to waiting") {
            summary(id).waitingToRetry && summary(id).error != "Connection lost."
        }
        assertEquals("Could not reach the Server: nothing accepted a connection on that Host and port.", summary(id).error)

        manager.reconnectNow(id, spec)
        waitFor(timeoutMs = 10_000, message = "Retry Now didn't connect") {
            summary(id).status == SessionStatus.CONNECTED && server.shells.size == 2
        }
    }

    @Test
    fun `a server that never answers the TCP handshake fails within the connect timeout`() {
        val started = System.nanoTime()
        val id = open(port = link.stalledPort)
        waitFor(timeoutMs = 10_000, message = "a connect that never completes did not time out") {
            summary(id).status == SessionStatus.FAILED
        }
        report("connect-timeout", started)
        assertEquals("The Server did not respond in time.", summary(id).error)
        assertTrue(server.shells.isEmpty())
    }

    @Test
    fun `a local server that never answers is explained when Android blocks the local network`() {
        val asked = mutableListOf<String>()
        manager.networkBlocked = { asked += it; true }
        val id = open(port = link.stalledPort)
        waitFor(timeoutMs = 10_000, message = "never failed") { summary(id).status == SessionStatus.FAILED }
        assertEquals(LOCAL_NETWORK_BLOCKED, summary(id).error)
        assertTrue(summary(id).localNetworkBlocked)
        assertEquals(listOf("127.0.0.1"), asked)
    }

    private companion object {
        val FAST = SshTimings(connectTimeoutMs = 2_000, keepAliveIntervalSec = 1, keepAliveMaxMissed = 3)
    }
}

/**
 * Watches [status] for six seconds (six one-second keepalive periods, twice the missed-reply limit)
 * and fails on the first moment it isn't CONNECTED: a keepalive that misreads the server's answer
 * would drop a healthy session.
 */
internal fun assertStaysConnected(status: () -> SessionStatus) {
    val deadline = System.nanoTime() + 6_000_000_000
    while (System.nanoTime() < deadline) {
        val now = status()
        check(now == SessionStatus.CONNECTED) { "a healthy idle session went $now" }
        Thread.sleep(20)
    }
}
