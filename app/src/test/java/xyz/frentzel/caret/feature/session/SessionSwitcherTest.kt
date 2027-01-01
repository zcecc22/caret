package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.waitFor
import xyz.frentzel.caret.ui.design.CaretTheme

/** When the Session on screen closes or ends, the terminal asks where to go next. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SessionSwitcherTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val manager by lazy {
        val context = RuntimeEnvironment.getApplication()
        SessionManager(context, gate, KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
    }

    @After
    fun tearDown() {
        manager.disconnectAll()
        trust.close()
    }

    private fun open(port: Int = server.port): Long {
        server.passwords["alice"] = "hunter2"
        return manager.openSession(ConnectionSpec("127.0.0.1", port, "alice", AuthMethod.Password("hunter2"), hostId = null))
    }

    private fun show(id: Long) {
        compose.setContent {
            CaretTheme { SessionsScreen(sessionManager = manager, onServers = {}, onReconnect = {}, initialSessionId = id) }
        }
        compose.waitForIdle()
    }

    private fun awaitStatus(id: Long, status: SessionStatus) {
        waitFor(message = "never $status") { manager.summaries.value.first { it.id == id }.status == status }
        compose.waitForIdle()
    }

    private fun assertSwitcher() {
        compose.onNodeWithText("Servers").assertExists()
        compose.onNodeWithText("Close Session").assertDoesNotExist()
    }

    private fun assertNoSheet() = compose.onNodeWithText("Servers").assertDoesNotExist()

    @Test
    fun `closing the shown Session asks where to go next`() {
        val other = open()
        val shown = open()
        show(shown)
        awaitStatus(shown, SessionStatus.CONNECTED)
        assertNoSheet()
        compose.onNodeWithContentDescription("2 Sessions", substring = true).performClick()
        compose.onNodeWithText("Close Session").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(other), manager.summaries.value.map { it.id })
        assertSwitcher()
    }

    @Test
    fun `closing a failed Session asks too`() {
        open()
        val failed = open(port = java.net.ServerSocket(0).use { it.localPort })
        show(failed)
        awaitStatus(failed, SessionStatus.FAILED)
        assertNoSheet()
        compose.onNodeWithText("Close Session").performClick()
        compose.waitForIdle()
        assertSwitcher()
    }

    private fun awaitGone(id: Long) = waitFor(message = "still listed") { manager.summaries.value.none { it.id == id } }

    /** `exit` or Ctrl+D used to leave the Session in the list as closed. */
    @Test
    fun `a Shell that ends on screen closes its Session, and asks`() {
        val other = open()
        val shown = open()
        show(shown)
        awaitStatus(shown, SessionStatus.CONNECTED)
        assertNoSheet()
        server.awaitShell().exit(0)
        awaitGone(shown)
        compose.waitForIdle()
        assertEquals(listOf(other), manager.summaries.value.map { it.id })
        assertSwitcher()
    }

    /** A second Ctrl+D went to the next Session's Shell, and ended that too. */
    @Test
    fun `what is typed after the end doesn't reach the next Session until it is picked`() {
        val next = open()
        val shown = open()
        show(shown)
        awaitStatus(shown, SessionStatus.CONNECTED)
        server.awaitShell().exit(0)
        awaitGone(shown)
        compose.waitForIdle()
        awaitStatus(next, SessionStatus.CONNECTED)
        waitFor(message = "no second Shell") { server.shells.size == 2 }
        val shell = server.shells.last()
        val terminal = compose.onNodeWithContentDescription("Terminal, ", substring = true)
        terminal.performTextInput("x")
        compose.waitForIdle()
        compose.onNodeWithText("127.0.0.1").performClick()
        compose.waitForIdle()
        assertNoSheet()
        terminal.performTextInput("y")
        waitFor(message = "typing never reached the picked Session") { compose.waitForIdle(); shell.receivedText().contains("y") }
        assertEquals("y", shell.receivedText())
    }

    /** Android can end a screen that is away: another server's Session was then shown without a word. */
    @Test
    fun `a Shell that ended while the screen was gone asks too`() {
        open()
        val shown = open()
        var visible by mutableStateOf(true)
        compose.setContent {
            val saved = rememberSaveableStateHolder()
            CaretTheme {
                if (visible) saved.SaveableStateProvider("terminal") {
                    SessionsScreen(sessionManager = manager, onServers = {}, onReconnect = {}, initialSessionId = shown)
                }
            }
        }
        compose.waitForIdle()
        visible = false
        compose.waitForIdle()
        manager.closeSession(shown)
        visible = true
        compose.waitForIdle()
        assertSwitcher()
    }

    /** Or its Close Session would be the next Session's. */
    @Test
    fun `a Shell that ends under the open sheet turns it into the switcher`() {
        open()
        val shown = open()
        show(shown)
        awaitStatus(shown, SessionStatus.CONNECTED)
        compose.onNodeWithContentDescription("2 Sessions", substring = true).performClick()
        compose.onNodeWithText("Close Session").assertExists()
        server.awaitShell().exit(0)
        awaitGone(shown)
        compose.waitForIdle()
        assertSwitcher()
    }

    @Test
    fun `a Shell that ends in the background doesn't ask`() {
        val ends = open()
        manager.beginConnectIfNeeded(ends, 48, 30, 8, 16)
        awaitStatus(ends, SessionStatus.CONNECTED)
        val shell = server.awaitShell()
        show(open())
        shell.exit(0)
        awaitGone(ends)
        compose.waitForIdle()
        assertNoSheet()
    }

    /** Ends the shown Session, then opens another as a notification does, [together] in one frame or not. */
    private fun openAnotherAfterTheEnd(together: Boolean) {
        val other = open()
        val shown = open()
        var target by mutableStateOf(shown)
        var timesOpened by mutableIntStateOf(1)
        compose.setContent {
            CaretTheme {
                SessionsScreen(manager, onServers = {}, onReconnect = {}, initialSessionId = target, timesOpened = timesOpened)
            }
        }
        compose.waitForIdle()
        // Only this one: the other waits to be measured, so the first Shell is this one's.
        awaitStatus(shown, SessionStatus.CONNECTED)
        val shell = server.awaitShell()
        if (together) compose.mainClock.autoAdvance = false
        shell.exit(0)
        awaitGone(shown)
        if (!together) {
            compose.waitForIdle()
            assertSwitcher()
        }
        target = other
        timesOpened++
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(other, manager.shownSessionId)
        assertNoSheet()
    }

    @Test
    fun `a Session opened by its notification is not left under the switcher`() = openAnotherAfterTheEnd(together = false)

    @Test
    fun `nor when the shown one ended while Caret was away`() = openAnotherAfterTheEnd(together = true)
}
