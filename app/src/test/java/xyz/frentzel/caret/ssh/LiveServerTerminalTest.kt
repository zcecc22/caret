package xyz.frentzel.caret.ssh

import android.app.Application
import android.content.ClipboardManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.TestShell
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor
import java.util.Base64

/**
 * The terminal engine's escape sequences that reach Android, end to end: a real SSH session, the
 * Termux engine, and Robolectric's framework (the engine decodes OSC 52 with `android.util.Base64`,
 * and the clipboard is the platform's). Terminal behaviour, not SSH, so it runs on the app's
 * backend only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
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
    private val connection by lazy { SshConnection(scope, app, testBackend, {}, {}) }

    @After
    fun tearDown() {
        connection.disconnect()
        trust.close()
        scope.cancel()
    }

    @Test
    fun `an OSC 52 from the remote app sets the clipboard`() = runBlocking {
        server.passwords["alice"] = "hunter2"
        connection.connect(
            "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
            verifierIn(dir.root, gate), cols = 80, rows = 24,
        )
        val shell: TestShell = server.awaitShell()
        val copied = "copied from tmux \u2713"
        val payload = Base64.getEncoder().encodeToString(copied.toByteArray(Charsets.UTF_8))
        shell.send("\u001b]52;c;$payload\u0007")

        val clipboard = app.getSystemService(ClipboardManager::class.java)
        waitFor(message = "clipboard never set") { clipboard.primaryClip != null }
        assertEquals(copied, clipboard.primaryClip!!.getItemAt(0).text.toString())
    }
}
