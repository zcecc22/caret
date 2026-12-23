package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.EmptyHostDao
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.terminal.TerminalScheme
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.screenshot
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.waitFor

/**
 * The real terminal screen over real SSH sessions to the test server, for design review and the
 * README (see testing/Screenshots.kt). The shell's output is scripted; everything that draws it,
 * the renderer, session tabs and key row, is the app's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class LiveSessionScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()

        private const val PROMPT = "\u001b[1;32mdeploy@prod\u001b[0m:\u001b[1;34m~\u001b[0m$ "

        /** What the first session's shell prints: a short, ordinary admin session. */
        private val OUTPUT = listOf(
            PROMPT + "uptime",
            " 09:41:07 up 41 days,  load average: 0.08, 0.11",
            PROMPT + "ls",
            "\u001b[1;34mapps\u001b[0m  \u001b[1;34mbackups\u001b[0m  \u001b[1;32mdeploy.sh\u001b[0m  notes.md",
            PROMPT + "systemctl status nginx",
            "\u001b[1;32m●\u001b[0m nginx.service - A high performance web server",
            "     Loaded: loaded (nginx.service; enabled)",
            "     Active: \u001b[1;32mactive (running)\u001b[0m since Mon",
            "   Main PID: 812 (nginx)",
            "      Tasks: 3 (limit: 4557)",
            "     Memory: 6.1M",
            PROMPT + "tail -n 3 access.log",
            "\u001b[33m203.0.113.9\u001b[0m - - \"GET / HTTP/2.0\" \u001b[32m200\u001b[0m 612",
            "\u001b[33m203.0.113.9\u001b[0m - - \"GET /app.js HTTP/2.0\" \u001b[32m200\u001b[0m 4.1k",
            "\u001b[33m198.51.100.4\u001b[0m - - \"GET /admin HTTP/2.0\" \u001b[31m403\u001b[0m 162",
            PROMPT,
        ).joinToString("\r\n")
    }

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val manager by lazy {
        val context = RuntimeEnvironment.getApplication()
        SessionManager(context, EmptyHostDao(), gate, KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
    }

    @After
    fun tearDown() {
        manager.disconnectAll()
        trust.close()
    }

    @Test
    fun terminal() {
        // What CaretApplication does at startup: new emulators take the Selenized palette.
        TerminalScheme.applyAsDefault()
        server.passwords["alice"] = "hunter2"
        val login = AuthMethod.Password("hunter2")
        val prod = manager.openSession(ConnectionSpec("127.0.0.1", server.port, "alice", login, hostId = 1))
        val pi = manager.openSession(ConnectionSpec("127.0.0.1", server.port, "alice", login, hostId = 2))
        // The screen starts only the tab it shows; the other is started here, as switching to it would.
        manager.beginConnectIfNeeded(prod, 48, 30, 8, 16)
        waitFor(message = "the first session never connected") { status(prod) == SessionStatus.CONNECTED }
        manager.beginConnectIfNeeded(pi, 48, 30, 8, 16)
        waitFor(message = "the second session never connected") { status(pi) == SessionStatus.CONNECTED }
        val hosts = listOf(host(1, "Production"), host(2, "Raspberry Pi"))

        compose.screenshot(
            "terminal-session",
            beforeCapture = {
                // The selected session is the first opened, so its shell is the first one the server started.
                server.awaitShell(0).send("\u001b[2J\u001b[H$OUTPUT")
                val emulator = manager.summaries.value.first { it.id == prod }.connection!!.emulator
                waitFor(message = "output never reached the screen") {
                    runBlocking(Dispatchers.Main) { emulator.screen.transcriptText.contains("403") }
                }
            },
        ) {
            SessionsScreen(sessionManager = manager, onNewSession = {}, onBack = {}, hosts = hosts, initialSessionId = prod)
        }
    }

    private fun status(id: Long) = manager.summaries.value.first { it.id == id }.status

    private fun host(id: Long, label: String) = HostEntity(
        id = id, label = label, hostname = "127.0.0.1", port = 22, username = "alice",
        credentialId = 1, lastConnectedAt = null, createdAt = 0,
    )
}
