package xyz.frentzel.caret.ssh

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.terminal.isImageCell
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.TestShell
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/**
 * The terminal engine's escape sequences that reach Android, end to end: a real SSH session, the
 * Termux engine, and Robolectric's framework (the engine decodes OSC 52 with `android.util.Base64`
 * and images with BitmapFactory, hence native graphics, and the clipboard is the platform's).
 * Terminal behaviour, not SSH, so it runs on the app's backend only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Robolectric would otherwise install Conscrypt JVM-wide, ahead of the providers the sshj tests use.
@ConscryptMode(ConscryptMode.Mode.OFF)
class LiveServerTerminalTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val app = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private var mayWriteClipboard = true
    private val connection by lazy { SshConnection(scope, app, testBackend, {}, {}, { mayWriteClipboard }) }

    @After
    fun tearDown() {
        connection.disconnect()
        trust.close()
        scope.cancel()
    }

    private suspend fun connect(): TestShell {
        server.passwords["alice"] = "hunter2"
        connection.connect(
            "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
            verifierIn(dir.root, gate), cols = 80, rows = 24,
            cellWidthPx = CELL_WIDTH_PX, cellHeightPx = CELL_HEIGHT_PX,
        )
        return server.awaitShell()
    }

    private suspend fun screenText(): String =
        withContext(Dispatchers.Main) { connection.emulator.screen.transcriptText }

    private suspend fun imageCells(): Int = withContext(Dispatchers.Main) {
        val emulator = connection.emulator
        (0 until emulator.mRows).sumOf { row ->
            val line = emulator.screen.allocateFullLineIfNecessary(emulator.screen.externalToInternalRow(row))
            (0 until emulator.mColumns).count { isImageCell(line.getStyle(it)) }
        }
    }

    @Test
    fun `an OSC 52 from the remote app sets the clipboard`() = runBlocking {
        val shell = connect()
        val copied = "copied from tmux \u2713"
        val payload = Base64.getEncoder().encodeToString(copied.toByteArray(Charsets.UTF_8))
        shell.send("\u001b]52;c;$payload\u0007")

        val clipboard = app.getSystemService(ClipboardManager::class.java)
        waitFor(message = "clipboard never set") { clipboard.primaryClip != null }
        assertEquals(copied, clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    fun `a server that may not write the clipboard leaves it alone`() = runBlocking {
        val shell = connect()
        mayWriteClipboard = false
        val payload = Base64.getEncoder().encodeToString("rm -rf ~".toByteArray())
        shell.send("\u001b]52;c;$payload\u0007done")
        waitFor(message = "output never arrived") { runBlocking { screenText().contains("done") } }
        assertEquals(null, app.getSystemService(ClipboardManager::class.java).primaryClip)
    }

    @Test
    fun `a server that asks for the clipboard gets nothing, and it stays as it was`() = runBlocking {
        val clipboard = app.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("", "a Password"))
        val shell = connect()
        // The cell size report shows that the question before it was handled.
        shell.send("\u001b]52;c;?\u0007\u001b[16t")
        waitFor(message = "no cell size report") { shell.receivedText().contains("\u001b[6;") }
        assertEquals("\u001b[6;${CELL_HEIGHT_PX};${CELL_WIDTH_PX}t", shell.receivedText())
        assertEquals("a Password", clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test
    fun `an inline image from the remote never reaches the engine, and the text around it does`() = runBlocking {
        val shell = connect()
        shell.send("before\u001b]1337;File=inline=1;width=4;height=2:$RED_PIXEL_PNG\u0007after")
        waitFor(message = "text after the image never drawn") { runBlocking { screenText().contains("beforeafter") } }
        assertEquals(0, imageCells())
    }

    @Test
    fun `pixel size queries answer with the measured cell size, and follow a font change`() = runBlocking {
        val shell = connect()
        shell.send("\u001b[16t")
        waitFor(message = "no cell size report") { shell.receivedText().contains("\u001b[6;") }
        assertTrue(shell.receivedText(), shell.receivedText().contains("\u001b[6;${CELL_HEIGHT_PX};${CELL_WIDTH_PX}t"))

        // Same grid, bigger font: only the pixels change.
        connection.resize(80, 24, CELL_WIDTH_PX + 2, CELL_HEIGHT_PX + 4)
        shell.send("\u001b[16t")
        waitFor(message = "no report after the font change") {
            shell.receivedText().contains("\u001b[6;${CELL_HEIGHT_PX + 4};${CELL_WIDTH_PX + 2}t")
        }
    }

    @Test
    fun `an engine failure on server output ends only that session, as a drop`() = runBlocking {
        val drops = java.util.concurrent.LinkedBlockingQueue<Boolean>()
        val failing = object : SshConnection(scope, app, testBackend, { clean -> drops.add(clean) }, {}) {
            override fun appendToEmulator(data: ByteArray, length: Int) {
                if (String(data, 0, length).contains("boom")) throw IllegalStateException("engine bug")
                super.appendToEmulator(data, length)
            }
        }
        server.passwords["alice"] = "hunter2"
        failing.connect(
            "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
            verifierIn(dir.root, gate), cols = 80, rows = 24,
        )
        try {
            server.awaitShell().send("boom")
            val clean = drops.poll(10, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals("the session was not reported as dropped", false, clean)
        } finally {
            failing.disconnect()
        }
    }

    private companion object {
        const val CELL_WIDTH_PX = 10
        const val CELL_HEIGHT_PX = 20

        // A 1x1 red PNG.
        const val RED_PIXEL_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="
    }
}
