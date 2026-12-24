package xyz.frentzel.caret.ssh

import android.content.Intent
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import xyz.frentzel.caret.MainActivity
import xyz.frentzel.caret.appContainer

/**
 * The app as it ships: starts it, then signs in to a real `sshd` with an Ed25519 Key and runs a
 * command. A class R8 wrongly removed fails here. `tools/device-tests.sh` starts the server and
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
        try {
            val result = container.remoteExec.runCapture(
                "smoke test",
                checkNotNull(args.getString("sshHost")),
                checkNotNull(port),
                checkNotNull(args.getString("sshUser")),
                AuthMethod.PrivateKey(String(Base64.decode(args.getString("sshKey"), Base64.DEFAULT)), passphrase = null),
                "echo shrunk",
            )
            assertNull(result.error, result.error)
            assertEquals("shrunk", result.stdout.trim())
            assertEquals("asked to trust the Host Key once", 1, asked.get())
        } finally {
            answering.cancel()
        }
    }
}
