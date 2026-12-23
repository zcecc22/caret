package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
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
import xyz.frentzel.caret.core.prefs.WheelSpeed
import xyz.frentzel.caret.core.prefs.WheelSpeedPreferences
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.EmptyHostDao
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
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
        SessionManager(context, EmptyHostDao(), gate, KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
    }

    @After
    fun tearDown() {
        manager.disconnectAll()
        trust.close()
    }

    /** One connected session on screen whose shell has switched to [modes] (escape sequences). */
    private fun session(modes: String): TestShell {
        server.passwords["alice"] = "hunter2"
        val id = manager.openSession(ConnectionSpec("127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"), hostId = 1))
        val host = HostEntity(id = 1, label = "Production", hostname = "127.0.0.1", port = 22, username = "alice", credentialId = 1, lastConnectedAt = null, createdAt = 0)
        compose.setContent {
            CaretTheme { SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = listOf(host), initialSessionId = id) }
        }
        waitFor(message = "never connected") { manager.summaries.value.first { it.id == id }.status == SessionStatus.CONNECTED }
        val shell = server.awaitShell(0)
        shell.send(modes + "ready")
        val emulator = manager.summaries.value.first { it.id == id }.connection!!.emulator
        waitFor(message = "the modes never reached the terminal") {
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
    fun `with mouse tracking, wheel steps follow the Wheel speed setting`() {
        WheelSpeedPreferences.set(context, WheelSpeed.FAST)
        val shell = session("\u001b[?1000h\u001b[?1006h")
        drag(600f, slow = true)
        val fast = shell.count("\u001b[<64;")

        WheelSpeedPreferences.set(context, WheelSpeed.SLOW)
        compose.waitForIdle()
        drag(600f, slow = true)
        val slow = shell.count("\u001b[<64;") - fast
        assertTrue("a step per row: $fast steps", fast >= 5)
        assertTrue("a step per 5 rows: $slow steps against $fast", slow in 1..(fast / 4))
        WheelSpeedPreferences.set(context, WheelSpeed.SLOW)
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

    @Test
    fun `wheel speed lists the slowest first, which matches tmux`() {
        assertEquals(WheelSpeed.SLOW, WheelSpeedPreferences.get(context))
        assertEquals(5, WheelSpeed.SLOW.rowsPerStep)
    }
}
