package xyz.frentzel.caret.ssh

import android.content.Intent
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import xyz.frentzel.caret.MainActivity
import xyz.frentzel.caret.appContainer

/**
 * The app as it ships: starts it, then opens a Session on a real `sshd` with an Ed25519 Key and
 * runs a command in its shell. A class R8 wrongly removed fails here. `tools/device-tests.sh` starts the server and
 * passes its details; without them the server test is skipped.
 */
@RunWith(AndroidJUnit4::class)
class ShrunkSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun theAppStarts() {
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        instrumentation.runOnMainSync(activity::finish)
    }

    @Test
    fun signsInToARealServer() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val port = args.getString("sshPort")?.toInt()
        assumeTrue("no server given", port != null)
        val container = instrumentation.targetContext.appContainer
        val asked = AtomicInteger()
        val answering = launch(Dispatchers.IO) {
            container.hostVerificationGate.pending.collect { requests ->
                requests.values.forEach { asked.incrementAndGet(); it.decide(true) }
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val verifier = TofuKnownHostsVerifier(File(instrumentation.targetContext.filesDir, KNOWN_HOSTS_FILE_NAME), container.hostVerificationGate, 0L, "smoke test")
        val connection = SshConnection(scope, instrumentation.targetContext, container.sshBackend, {})
        try {
            connection.connect(
                checkNotNull(args.getString("sshHost")),
                checkNotNull(port),
                checkNotNull(args.getString("sshUser")),
                AuthMethod.PrivateKey(String(Base64.decode(args.getString("sshKey"), Base64.DEFAULT)), passphrase = null),
                verifier,
                cols = 80,
                rows = 24,
            )
            // The arithmetic is the server's: the echo of what was typed can't pass for the answer.
            withContext(Dispatchers.Main) { connection.write("echo shrunk$((40 + 2))\r") }
            withTimeout(20_000) {
                while (!withContext(Dispatchers.Main) { connection.emulator.screen.transcriptText }.contains("shrunk42")) delay(100)
            }
            assertEquals("asked to trust the Host Key once", 1, asked.get())
        } finally {
            connection.disconnect()
            scope.cancel()
            answering.cancel()
        }
    }
}
