package xyz.frentzel.caret.ssh

import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import xyz.frentzel.caret.testing.KiPrompt
import xyz.frentzel.caret.testing.KiRound
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.waitFor

/** [SessionManager] with real [SshConnection]s: tabs, drops, reconnects and closes against a real server. */
@RunWith(Parameterized::class)
class LiveServerSessionManagerTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    @get:Rule
    val jump = TestSshServer()

    private val gate = HostVerificationGate()
    private val questions = KeyboardInteractiveGate()
    private val notices = java.util.concurrent.CopyOnWriteArrayList<String>()
    private var acceptChangedKeys = true
    private val trust = HostKeyAnswerer(gate) { !it.isMismatch || acceptChangedKeys }
    private val manager by lazy {
        val context = FakeContext(dir.root)
        SessionManager(context, gate, questions, NoopSessionAlerts(context, notices), backend)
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
    fun `exit closes the Session and its connection`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.awaitShell().exit(0)
        waitFor(message = "still listed") { manager.summaries.value.isEmpty() }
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

    private fun dropAndTimeTheReconnect(): Long {
        val shells = server.shells.size
        val dropped = System.nanoTime()
        server.dropAllSessions()
        waitFor(message = "never reconnected") {
            server.shells.size > shells && manager.summaries.value.single().status == SessionStatus.CONNECTED
        }
        return (System.nanoTime() - dropped) / 1_000_000
    }

    /** Each drop used to start the backoff over: a server that ends every login was dialled every 2 s for good. */
    @Test
    fun `connections that drop at once are retried ever more slowly`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.awaitShell()
        repeat(5) { dropAndTimeTheReconnect() }
        val sixth = dropAndTimeTheReconnect()
        assertTrue("dialled again after $sixth ms", sixth >= 20L shl 5)
    }

    @Test
    fun `a Jump Host's question says who asks, and closing the session ends it`() {
        jump.keyboardInteractive = listOf(KiRound(listOf(KiPrompt("Verification code: ", false, "123456"))))
        val hop = ProxyHop("127.0.0.1", jump.port, "bob", AuthMethod.KeyboardInteractive(questions.newPrompter()))
        val spec = ConnectionSpec("127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"), hostId = null, proxyHops = listOf(hop))
        val id = manager.openSession(spec)
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        waitFor(message = "never asked") { questions.pending.value.isNotEmpty() }
        assertEquals("bob@127.0.0.1:${jump.port}", questions.pending.value.values.single().sessionLabel)
        manager.closeSession(id)
        waitFor(message = "the question outlived its session") { questions.pending.value.isEmpty() }
        waitFor(message = "the Jump Host login was left open") { jump.openSessions == 0 }
    }

    /** The last screen used to be cleared at the first retry, just when the user wants to read it. */
    @Test
    fun `the screen from before a drop stays readable until the new one is up`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.awaitShell().send("precious output")
        val old = manager.summaries.value.first { it.id == id }.connection
        waitFor(message = "output never arrived") {
            runBlocking(Dispatchers.Main) { old.emulator.screen.getSelectedText(0, 0, 80, 0).contains("precious") }
        }
        val held = CountDownLatch(1)
        server.passwordGate = held
        val checks = server.passwordChecks.get()
        server.dropAllSessions()
        waitFor(message = "never dialled again") { server.passwordChecks.get() > checks }
        val during = manager.summaries.value.first { it.id == id }
        assertEquals(SessionStatus.RECONNECTING, during.status)
        assertTrue("a new connection is being made", during.connection !== old)
        assertTrue("the old screen is gone", during.screen === old.emulator)
        held.countDown()
        awaitStatus(id, SessionStatus.CONNECTED)
        val after = manager.summaries.value.first { it.id == id }
        assertTrue("the new screen isn't shown", after.screen === after.connection.emulator)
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

    @Test
    fun `when a reconnect is refused for good, the user is told it stopped`() {
        val id = open()
        awaitStatus(id, SessionStatus.CONNECTED)
        server.passwords["alice"] = "changed"
        server.dropAllSessions()
        awaitStatus(id, SessionStatus.FAILED)
        assertEquals(listOf("stopped: Signing in failed."), notices)
    }

    /** Retry used to dial with what the server was saved as when the Session was opened. */
    @Test
    fun `a retry signs in with the settings it is given`() {
        server.passwords["alice"] = "corrected"
        val wrong = ConnectionSpec("127.0.0.1", server.port, "alice", AuthMethod.Password("typo"), hostId = 1)
        val id = manager.openSession(wrong)
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        awaitStatus(id, SessionStatus.FAILED)
        assertTrue("a first connection's failure is no notification", notices.isEmpty())
        manager.reconnectNow(id, wrong.copy(hostname = "localhost", authMethod = AuthMethod.Password("corrected")))
        awaitStatus(id, SessionStatus.CONNECTED)
        assertEquals("alice@localhost:${server.port}", manager.summaries.value.single().label)
    }
}
