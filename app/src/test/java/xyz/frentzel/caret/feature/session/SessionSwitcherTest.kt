package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

    @Test
    fun `a Shell that ends on screen asks, and its Session stays listed`() {
        val id = open()
        show(id)
        awaitStatus(id, SessionStatus.CONNECTED)
        assertNoSheet()
        server.awaitShell().exit(0)
        awaitStatus(id, SessionStatus.DISCONNECTED)
        assertSwitcher()
        assertEquals(listOf(id), manager.summaries.value.map { it.id })
    }

    @Test
    fun `a Session that had already ended opens without asking`() {
        val id = open()
        manager.beginConnectIfNeeded(id, 48, 30, 8, 16)
        awaitStatus(id, SessionStatus.CONNECTED)
        server.awaitShell().exit(0)
        awaitStatus(id, SessionStatus.DISCONNECTED)
        show(id)
        assertNoSheet()
    }
}
