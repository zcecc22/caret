package xyz.frentzel.caret.feature.session

import xyz.frentzel.caret.testing.saveDialog
import xyz.frentzel.caret.ui.design.CaretTheme
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import xyz.frentzel.caret.core.prefs.SessionLayoutPreferences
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
import xyz.frentzel.caret.testing.SampleData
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

    // Coloured as Home shows them (SampleData): Production by its group, the Pi by its own colour.
    private val hosts = listOf(
        host(1, "Production").copy(groupId = SampleData.work.id),
        host(2, "Raspberry Pi").copy(color = SampleData.hosts.first { it.id == 5L }.color),
    )

    /** Two connected sessions, Production selected; returns Production's id. */
    private fun twoSessions(): Long {
        // What CaretApplication does at startup: new emulators take the Selenized palette.
        TerminalScheme.applyAsDefault()
        server.passwords["alice"] = "hunter2"
        val login = AuthMethod.Password("hunter2")
        val prod = manager.openSession(ConnectionSpec("127.0.0.1", server.port, "alice", login, hostId = 1))
        val pi = manager.openSession(ConnectionSpec("127.0.0.1", server.port, "alice", login, hostId = 2))
        // The screen starts only the tab it shows, at its measured size; the background one is
        // started here, as switching to it would. Pi's shell is the server's first, Production's second.
        manager.beginConnectIfNeeded(pi, 48, 30, 8, 16)
        waitFor(message = "the background session never connected") { status(pi) == SessionStatus.CONNECTED }
        server.awaitShell(0)
        return prod
    }

    /** Sends [text] to Production's shell (the second the server started) and waits until [marker] shows. */
    private fun print(prod: Long, text: String, marker: String) {
        waitFor(message = "the shown session never connected") { status(prod) == SessionStatus.CONNECTED }
        server.awaitShell(1).send(text)
        val emulator = manager.summaries.value.first { it.id == prod }.connection!!.emulator
        waitFor(message = "output never reached the screen") {
            runBlocking(Dispatchers.Main) { emulator.screen.transcriptText.contains(marker) }
        }
    }

    private fun shot(name: String, prod: Long, beforeCapture: () -> Unit) =
        compose.screenshot(name, beforeCapture = beforeCapture) {
            SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = hosts, groups = SampleData.groups, initialSessionId = prod)
        }

    @Test
    fun terminal() {
        val prod = twoSessions()
        shot("terminal-session", prod) { print(prod, "\u001b[2J\u001b[H$OUTPUT", "403") }
    }

    @Test
    fun search() {
        val prod = twoSessions()
        shot("terminal-search", prod) {
            print(prod, "\u001b[2J\u001b[H$OUTPUT", "403")
            openSearch()
            compose.onNodeWithContentDescription("Search Scrollback").performTextInput("GET")
        }
    }

    @Test
    fun scrolledBack() {
        val prod = twoSessions()
        shot("terminal-scrolled-back", prod) {
            val log = (1..120).joinToString("\r\n") { "line $it of the build log: compiling module $it" }
            print(prod, "$log\r\n$PROMPT", "line 120 ")
            compose.onRoot().performTouchInput { swipeDown(startY = centerY - 400f, endY = centerY + 400f, durationMillis = 800) }
        }
    }

    @Test
    fun hardwareKeyboard() {
        SessionLayoutPreferences.setHideKeyBarWithKeyboard(RuntimeEnvironment.getApplication(), true)
        val prod = twoSessions()
        compose.screenshot("terminal-hardware-keyboard", beforeCapture = { print(prod, "\u001b[2J\u001b[H$OUTPUT", "403") }) {
            // A phone with a keyboard attached. Robolectric's qualifiers can't set hardKeyboardHidden.
            val attached = Configuration(LocalConfiguration.current).apply {
                keyboard = Configuration.KEYBOARD_QWERTY
                hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
            }
            CompositionLocalProvider(LocalConfiguration provides attached) {
                SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = hosts, groups = SampleData.groups, initialSessionId = prod)
            }
        }
    }

    @Test
    fun failed() {
        TerminalScheme.applyAsDefault()
        // A port nobody listens on: the connection is refused at once.
        val closed = java.net.ServerSocket(0).use { it.localPort }
        val id = manager.openSession(
            ConnectionSpec("127.0.0.1", closed, "alice", AuthMethod.Password("hunter2"), hostId = 1),
        )
        compose.screenshot("terminal-failed", beforeCapture = {
            waitFor(message = "the session never failed") { status(id) == SessionStatus.FAILED }
        }) {
            SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = hosts, groups = SampleData.groups, initialSessionId = id)
        }
    }

    /** Opens the session sheet from the pill in the key row. */
    private fun openSheet() {
        compose.onNodeWithContentDescription("Production, live, 2 sessions").performClick()
        compose.waitForIdle()
    }

    /** Opens scrollback search the way a user does: pill, then Search. */
    private fun openSearch() {
        openSheet()
        compose.onNodeWithText("Search").performClick()
        compose.waitForIdle()
    }

    @Test
    fun sessionSheet() {
        val prod = twoSessions()
        compose.setContent {
            CaretTheme {
                SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = hosts, groups = SampleData.groups, initialSessionId = prod)
            }
        }
        print(prod, "\u001b[2J\u001b[H$OUTPUT", "403")
        openSheet()
        compose.saveDialog("terminal-session-sheet", cropToSheet = true)
    }

    private fun status(id: Long) = manager.summaries.value.first { it.id == id }.status

    private fun host(id: Long, label: String) = HostEntity(
        id = id, label = label, hostname = "127.0.0.1", port = 22, username = "alice",
        credentialId = 1, lastConnectedAt = null, createdAt = 0,
    )
}
