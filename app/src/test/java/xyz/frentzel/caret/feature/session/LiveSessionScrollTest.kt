package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.terminal.DEFAULT_TERMINAL_PROFILE
import xyz.frentzel.caret.terminal.DEFAULT_TERMINAL_TEXT_SIZE_SP
import xyz.frentzel.caret.terminal.TerminalFontFamily
import xyz.frentzel.caret.terminal.TerminalRenderer
import xyz.frentzel.caret.terminal.TerminalSideInset
import xyz.frentzel.caret.terminal.resolveTerminalTypeface
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.TestShell
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.waitFor
import xyz.frentzel.caret.ui.design.CaretTheme

/**
 * Scrolling as the server sees it: a finger on the real terminal screen of a real session, and the
 * bytes that reach the test server's shell. The cases are the ones tmux and its kin depend on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
// Real font metrics: without them every cell measures 1 px and a drag is hundreds of rows.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveSessionScrollTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager by lazy {
        SessionManager(context, gate, KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
    }

    @After
    fun tearDown() {
        manager.disconnectAll()
        trust.close()
    }

    /** One connected session on screen whose shell has switched to [modes] (escape sequences). */
    private fun session(modes: String, scrolled: Boolean = false): TestShell {
        server.passwords["alice"] = "hunter2"
        val id = manager.openSession(ConnectionSpec("127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"), hostId = 1))
        val host = HostEntity(id = 1, label = "Production", hostname = "127.0.0.1", port = 22, username = "alice", credentialId = 1, createdAt = 0)
        compose.setContent {
            CaretTheme { SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = listOf(host), initialSessionId = id) }
        }
        waitFor(message = "never connected") { manager.summaries.value.first { it.id == id }.status == SessionStatus.CONNECTED }
        val shell = server.awaitShell(0)
        shell.send(modes + "ready")
        val emulator = manager.summaries.value.first { it.id == id }.connection!!.emulator
        waitFor(message = "the modes never reached the terminal") {
            scrolled && runBlocking(Dispatchers.Main) { emulator.screen.activeTranscriptRows > 100 } ||
                runBlocking(Dispatchers.Main) { emulator.screen.getSelectedText(0, 0, 80, 0).contains("ready") || emulator.isAlternateBufferActive }
        }
        compose.waitForIdle()
        return shell
    }

    /**
     * A drag of [distance] px down the terminal over [steps] moves. Slow ends with the finger held
     * still, so nothing flings; fast lets go mid-move.
     */
    private fun drag(distance: Float, slow: Boolean, steps: Int = 20) {
        compose.onRoot().performTouchInput {
            val start = Offset(centerX, height * 0.2f)
            down(start)
            repeat(steps) { moveBy(Offset(0f, distance / steps), delayMillis = if (slow) 40 else 8) }
            if (slow) {
                advanceEventTime(300)
                moveBy(Offset(0f, 0.01f))
            }
            up()
        }
        compose.waitForIdle()
    }

    private fun TestShell.count(sequence: String, settle: Int = 0): Int {
        Thread.sleep(300L + settle)
        return receivedText().windowed(sequence.length).count { it == sequence }
    }

    @Test
    fun `on the alternate screen a drag sends arrows, in the app's cursor-key mode`() {
        val shell = session("\u001b[?1049h")
        drag(600f, slow = true)
        val up = shell.count("\u001b[A")
        assertTrue("finger down should send ↑, sent $up", up >= 3)

        shell.send("\u001b[?1h")
        Thread.sleep(200)
        drag(600f, slow = true)
        assertTrue("application cursor mode sends ESC O A", shell.count("\u001bOA") >= 3)
    }

    @Test
    fun `with mouse tracking, a wheel step is sent per 3 rows`() {
        val shell = session("\u001b[?1000h\u001b[?1006h")
        val typeface = resolveTerminalTypeface(context, TerminalFontFamily.INCONSOLATA, null)
        val metrics = context.resources
        val textSize = DEFAULT_TERMINAL_TEXT_SIZE_SP.value * metrics.displayMetrics.density * metrics.configuration.fontScale
        val rowPx = TerminalRenderer(textSize.toInt(), typeface).fontLineSpacing
        val distance = rowPx * 3 * 5.5f
        drag(distance, slow = true)
        val steps = shell.count("\u001b[<64;")
        // The touch slop costs a little of the travel.
        assertTrue("a drag of 16.5 rows sent $steps steps", steps in 4..5)
    }

    /** tmux turns mouse tracking on, and holding a finger down used to do nothing there. */
    @Test
    fun `with mouse tracking, holding selects and dragging on extends, without a word to the server`() {
        val shell = session("\u001b[?1000h\u001b[?1006h\u001b[2J\u001b[Hready one two three\r\nfour five six")
        val sent = shell.receivedText()
        compose.onRoot().performTouchInput {
            val typeface = resolveTerminalTypeface(context, TerminalFontFamily.INCONSOLATA, null)
            val config = context.resources
            val textSize = DEFAULT_TERMINAL_TEXT_SIZE_SP.value * config.displayMetrics.density * config.configuration.fontScale
            val cells = TerminalRenderer(textSize.toInt(), typeface).cells
            val inset = TerminalSideInset.toPx()
            fun cell(column: Int, row: Int) = Offset(inset + cells.left(column) + cells.width / 2, cells.top(row) + cells.height / 2f)
            down(cell(7, 0)) // "one"
            advanceEventTime(700)
            moveTo(cell(2, 1), delayMillis = 40)
            moveTo(cell(3, 1), delayMillis = 40) // the end of "four"
            up()
        }
        compose.waitForIdle()
        // The screen, and a window for each selection handle.
        compose.onAllNodes(isRoot()).assertCountEquals(3)
        assertEquals("the server was told", sent, shell.receivedText())
    }

    @Test
    fun `a flick keeps scrolling after the finger lifts`() {
        val shell = session("\u001b[?1049h")
        drag(300f, slow = true)
        val held = shell.count("\u001b[A")
        drag(300f, slow = false, steps = 6)
        val flicked = shell.count("\u001b[A", settle = 1500) - held
        assertTrue("the same travel flicked went $flicked rows, held $held", flicked > held * 2)
    }

    /**
     * The bug behind "scrolling doesn't work reliably": the terminal's invisible input field sat
     * inside the gesture area and, given the moves first, took a quick swipe for itself, so the
     * terminal saw no movement at all. The moves are claimed on the Initial pass now, like the down.
     */
    @Test
    fun `a fast swipe is not lost to the input field`() {
        val shell = session("\u001b[?1049h")
        drag(300f, slow = false, steps = 6)
        val rows = shell.count("\u001b[A", settle = 1500)
        assertTrue("a quick 300 px swipe sent $rows rows", rows >= 6)
    }

    /**
     * The grid is drawn at the font's real advance (which may be fractional), while touches used to divide by
     * it truncated, so the error grew with the column; and rows start a little below the top of the
     * box, so a touch low on a row counted as the next one.
     */
    @Test
    fun `a tap lands on the cell under the finger, out to the right edge and the foot of a row`() {
        TerminalProfilePreferences.set(context, DEFAULT_TERMINAL_PROFILE.copy(fontFamily = TerminalFontFamily.JETBRAINS_MONO.name))
        val shell = session("\u001b[?1000h\u001b[?1006h")
        val emulator = manager.summaries.value.first().connection.emulator
        val density = context.resources.displayMetrics.density
        val typeface = resolveTerminalTypeface(context, TerminalFontFamily.JETBRAINS_MONO, null)
        val textSize = DEFAULT_TERMINAL_TEXT_SIZE_SP.value * density * context.resources.configuration.fontScale
        val renderer = TerminalRenderer(textSize.toInt(), typeface)
        val column = emulator.mColumns - 1
        val row = 5
        val x = TerminalSideInset.value * density + (column + 0.5f) * renderer.fontWidth
        val y = renderer.fontLineSpacingAndAscent + (row + 1) * renderer.fontLineSpacing - 2f
        compose.onRoot().performTouchInput { down(Offset(x, y)); advanceEventTime(30); up() }
        waitFor(message = "no click reached the shell") { shell.receivedText().contains("\u001b[<0;") }
        assertTrue(
            "wanted column ${column + 1}, row ${row + 1} at advance ${renderer.fontWidth}, got ${shell.receivedText().filter { it != '\u001b' }}",
            shell.receivedText().contains("\u001b[<0;${column + 1};${row + 1}M"),
        )
    }

    @Test
    fun `typing while scrolled back returns to the prompt`() {
        val shell = session((1..200).joinToString("") { "line $it\r\n" }, scrolled = true)
        drag(600f, slow = true)
        compose.onNodeWithContentDescription("Jump to bottom", substring = true).assertExists()
        compose.onNodeWithContentDescription("Terminal, ", substring = true).performTextInput("x")
        compose.waitForIdle()
        waitFor(message = "the key never reached the shell") { shell.receivedText().contains("x") }
        compose.onNodeWithContentDescription("Jump to bottom", substring = true).assertDoesNotExist()
    }

    /** Whether the cursor is ever hidden while [ms] of the app's time pass. */
    private fun blinksWithin(ms: Long): Boolean {
        val emulator = manager.summaries.value.first().connection.emulator
        repeat((ms / 100).toInt()) {
            compose.mainClock.advanceTimeBy(100)
            if (compose.runOnIdle { !emulator.shouldCursorBeVisible() }) return true
        }
        return false
    }

    @Test
    fun `the cursor blinks while connected, and stays put once the session has ended`() {
        val shell = session("")
        assertTrue("never blinked", blinksWithin(1_500))
        shell.exit(0)
        waitFor(message = "never ended") { manager.summaries.value.first().status != SessionStatus.CONNECTED }
        compose.waitForIdle()
        assertTrue("still blinking after the end", !blinksWithin(1_500))
    }
}
