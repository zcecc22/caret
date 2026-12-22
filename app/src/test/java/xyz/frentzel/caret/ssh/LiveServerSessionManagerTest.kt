package xyz.frentzel.caret.ssh

import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.waitFor
import java.util.concurrent.CountDownLatch

/** [SessionManager] with real [SshConnection]s: tabs, drops, reconnects and closes against a real server. */
@RunWith(Parameterized::class)
class LiveServerSessionManagerTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private var acceptChangedKeys = true
    private val trust = HostKeyAnswerer(gate) { !it.isMismatch || acceptChangedKeys }
    private val manager by lazy {
        val context = FakeContext(dir.root)
        SessionManager(context, EmptyHostDao(), gate, KeyboardInteractiveGate(), NoopSessionAlerts(context), backend)
            .apply { reconnectInitialDelayMs = 20 }
    }

    @After
    fun tearDown() {
        manager.disconnectAll()
        trust.close()
    }

    private fun open(): Long {
        server.passwords["alice"] = "hunter2"
        val spec = ConnectionSpec("127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"), hostId = null)
        return manager.openSession(spec).also { manager.beginConnectIfNeeded(it, 80, 24, 8, 16) }
    }

    private fun status(id: Long) = manager.summaries.value.first { it.id == id }.status

    private fun awaitStatus(id: Long, wanted: SessionStatus) {
        try {
            waitFor(message = "") { status(id) == wanted }
        } catch (_: IllegalStateException) {
            throw AssertionError("never reached $wanted (still ${status(id)})")
        }
    }

    @Test
    fun `a session connects and shows as connected`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        assertEquals(80 to 24, server.awaitShell().sizes.first())
    }

    @Test
    fun `a resize while connecting reaches the server once connected`() {
        val held = CountDownLatch(1)
        server.passwordGate = held
        val id = open()
        waitFor(message = "login never started") { server.passwordChecks.get() > 0 }
        manager.updateSize(id, 100, 30, 8, 16)
        held.countDown()
        awaitStatus(id, SessionStatus.CONNECTED)
        val shell = server.awaitShell()
        waitFor(message = "size stayed ${shell.sizes}") { shell.sizes.lastOrNull() == 100 to 30 }
    }

    @Test
    fun `closing a tab while it logs in leaves no session on the server`() {
        val held = CountDownLatch(1)
        server.passwordGate = held
        val id = open()
        waitFor(message = "login never started") { server.passwordChecks.get() > 0 }
        manager.closeSession(id)
        held.countDown()
        waitFor(message = "session left open") { server.openSessions == 0 }
        assertTrue(manager.summaries.value.isEmpty())
        assertTrue(server.shells.isEmpty())
    }

    @Test
    fun `exit ends the tab as disconnected and closes the connection`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.awaitShell().exit(0)
        awaitStatus(id, SessionStatus.DISCONNECTED)
        waitFor(message = "transport left open") { server.openSessions == 0 }
    }

    @Test
    fun `a dropped connection reconnects by itself`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.awaitShell()
        server.dropAllSessions()
        waitFor(message = "never reconnected") { server.shells.size == 2 && status(id) == SessionStatus.CONNECTED }
    }

    @Test
    fun `a reconnect the server refuses stops instead of retrying`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.passwords["alice"] = "changed"
        server.dropAllSessions()
        awaitStatus(id, SessionStatus.FAILED)
        val checks = server.passwordChecks.get()
        // A negative check needs a bounded wait: 25 backoff periods would hold several retries.
        Thread.sleep(500)
        assertEquals(checks, server.passwordChecks.get())
        assertEquals(SessionStatus.FAILED, status(id))
    }

    @Test
    fun `a reconnect whose changed host key the user refuses stops instead of asking again`() {
        acceptChangedKeys = false
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.rotateHostKey()
        server.dropAllSessions()
        awaitStatus(id, SessionStatus.FAILED)
        val asked = trust.seen.count { it.isMismatch }
        Thread.sleep(500)
        assertEquals(asked, trust.seen.count { it.isMismatch })
        assertEquals(1, asked)
    }
}
