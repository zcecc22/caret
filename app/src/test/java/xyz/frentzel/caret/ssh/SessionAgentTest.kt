package xyz.frentzel.caret.ssh

import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.port.SshStreams
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireWriter
import xyz.frentzel.caret.testing.newEcKeyPair
import xyz.frentzel.caret.testing.waitFor

/** The question after a refusal, which nobody may ever answer: the user can have left Caret. */
class SessionAgentTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun stop() = scope.cancel()

    @Test
    fun `an unanswered question holds requests up once, not each of them again`() {
        val gate = SignatureGate()
        val prompts = AtomicInteger()
        scope.launch { gate.serve { it.title == "probe" || prompts.incrementAndGet() > 1 } }
        waitFor(message = "no screen") { gate.confirm(Any(), SignPrompt("probe", "")) == null }
        val pair = newEcKeyPair()
        val agent = SessionAgent(this, scope, questionMs = 2_000) {}
        val handler = agent.handlerFor(
            listOf(AgentKey(pair.private, pair.public, "laptop", SignApproval(gate, "laptop"))), "nas", { throw IOException("no exec") },
        ) { null }
        val toAgent = PipedOutputStream()
        val fromAgent = PipedInputStream(64 * 1024)
        val answers = PipedOutputStream(fromAgent)
        val requests = PipedInputStream(toAgent, 64 * 1024)
        handler.open(object : SshStreams {
            override val input = requests
            override val output = answers
            override fun close() = answers.close()
        })
        val request = SshWireWriter().byte(13).string(SshPublicKey.of(pair.public).blob).string("data").uint32(0).bytes()

        /** Whether it was signed, and after how many milliseconds. */
        fun sign(): Pair<Boolean, Long> {
            val start = System.nanoTime()
            writeAgentFrame(toAgent, request)
            val signed = readAgentFrame(fromAgent)!!.first() == 14.toByte()
            return signed to (System.nanoTime() - start) / 1_000_000
        }
        assertFalse(sign().first)
        val (second, held) = sign()
        assertTrue(second)
        assertTrue("the question was covered after $held ms", held > 1_000)
        val (third, waited) = sign()
        assertTrue(third)
        assertTrue("held up again, for $waited ms", waited < 1_000)
        agent.end()
    }
}
