package xyz.frentzel.caret.ssh

import java.io.IOException
import java.security.KeyPairGenerator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey

class SignatureGateTest {
    private val prompt = SignPrompt("t", "s")

    private fun confirmAsync(gate: SignatureGate, owner: Any = Any()) =
        runBlockingAsync { gate.confirm(owner, prompt) }

    private fun <T> runBlockingAsync(block: () -> T) =
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async { block() }

    private suspend fun awaitScreen(gate: SignatureGate) {
        while (gate.confirm(Any(), prompt) == SignRefusal.NO_SCREEN) delay(5)
    }

    /** [awaitScreen]'s probe is always the first prompt [serve] sees; approve it, then behave as [rest]. */
    private fun probeThen(rest: suspend () -> Boolean): suspend (SignPrompt) -> Boolean {
        var probed = false
        return { if (probed) rest() else { probed = true; true } }
    }

    @Test
    fun noScreenRefusesImmediately() {
        assertEquals(SignRefusal.NO_SCREEN, SignatureGate().confirm(Any(), prompt))
    }

    @Test
    fun approvedPromptReturnsNull() = runBlocking {
        val gate = SignatureGate()
        val serving = launch(Dispatchers.Default) { gate.serve { true } }
        awaitScreen(gate)
        assertNull(confirmAsync(gate).await())
        serving.cancelAndJoin()
    }

    @Test
    fun declinedPromptIsDeclined() = runBlocking {
        val gate = SignatureGate()
        val serving = launch(Dispatchers.Default) { gate.serve(probeThen { false }) }
        awaitScreen(gate)
        assertEquals(SignRefusal.DECLINED, confirmAsync(gate).await())
        serving.cancelAndJoin()
    }

    @Test
    fun unansweredPromptTimesOut() = runBlocking {
        val gate = SignatureGate(100, { System.nanoTime() / 1_000_000 })
        val serving = launch(Dispatchers.Default) { gate.serve(probeThen { awaitCancellation() }) }
        awaitScreen(gate)
        assertEquals(SignRefusal.TIMED_OUT, confirmAsync(gate).await())
        serving.cancelAndJoin()
    }

    @Test
    fun cancelReleasesABlockedConfirm() = runBlocking {
        val gate = SignatureGate()
        val prompting = CompletableDeferred<Unit>()
        val serving = launch(Dispatchers.Default) {
            gate.serve(probeThen { prompting.complete(Unit); awaitCancellation() })
        }
        awaitScreen(gate)
        val owner = Any()
        val blocked = confirmAsync(gate, owner)
        prompting.await()
        gate.cancel(owner)
        assertEquals(SignRefusal.CANCELLED, blocked.await())
        serving.cancelAndJoin()
    }

    @Test
    fun cancellingServeMidPromptReleasesConfirm() = runBlocking {
        val gate = SignatureGate()
        val prompting = CompletableDeferred<Unit>()
        val serving = launch(Dispatchers.Default) {
            gate.serve(probeThen { prompting.complete(Unit); awaitCancellation() })
        }
        awaitScreen(gate)
        val blocked = confirmAsync(gate)
        prompting.await()
        serving.cancelAndJoin()
        assertEquals(SignRefusal.CANCELLED, blocked.await())
        assertEquals(SignRefusal.NO_SCREEN, gate.confirm(Any(), prompt))
    }

    @Test
    fun leavingTheScreenMidPromptIsCancelledEvenIfThePrompterSwallowsIt() = runBlocking {
        val gate = SignatureGate()
        val prompting = CompletableDeferred<Unit>()
        val serving = launch(Dispatchers.Default) {
            gate.serve(probeThen { prompting.complete(Unit); runCatching { awaitCancellation() }.isSuccess })
        }
        awaitScreen(gate)
        val blocked = confirmAsync(gate)
        prompting.await()
        serving.cancelAndJoin()
        assertEquals(SignRefusal.CANCELLED, blocked.await())
    }

    @Test
    fun interruptingABlockedConfirmDismissesItsPrompt() = runBlocking {
        val gate = SignatureGate()
        val prompting = CompletableDeferred<Unit>()
        val dismissed = CompletableDeferred<Unit>()
        val serving = launch(Dispatchers.Default) {
            gate.serve(probeThen {
                prompting.complete(Unit)
                try { awaitCancellation() } finally { dismissed.complete(Unit) }
            })
        }
        awaitScreen(gate)
        var result: SignRefusal? = null
        val caller = Thread { result = gate.confirm(Any(), prompt) }.apply { start() }
        prompting.await()
        caller.interrupt()
        caller.join(5_000)
        assertEquals(SignRefusal.CANCELLED, result)
        withTimeout(5_000) { dismissed.await() }
        serving.cancelAndJoin()
    }

    private class FakeSigner : SshSigner {
        private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        private val inner = JcaSigner(pair.private, SshPublicKey.of(pair.public))
        var signCalls = 0
        override val publicKey: SshPublicKey get() = inner.publicKey
        override val algorithms: List<String> get() = inner.algorithms
        override fun sign(algorithm: String, data: ByteArray): ByteArray { signCalls++; return inner.sign(algorithm, data) }
    }

    @Test
    fun gatedSignerOnlyConsultsOnSign() {
        val inner = FakeSigner()
        var asked = 0
        val gated = gatedSigner(inner) { asked++; null }

        gated.publicKey
        gated.algorithms
        assertEquals(0, asked)
        gated.sign("ssh-ed25519", byteArrayOf(1))
        gated.sign("ssh-ed25519", byteArrayOf(2))
        assertEquals(2, asked)
        assertEquals(2, inner.signCalls)
    }

    @Test
    fun gatedSignerRefusalIsAnIoExceptionAndSkipsTheKey() {
        val inner = FakeSigner()
        val gated = gatedSigner(inner) { SignRefusal.DECLINED }

        val thrown = assertThrows(SignatureRefused::class.java) { gated.sign("ssh-ed25519", byteArrayOf(1)) }
        assertTrue(thrown is IOException)
        assertEquals(0, inner.signCalls)
    }

    // --- Approval periods ---------------------------------------------------------------------

    private var now = 0L
    private val prompts = java.util.concurrent.atomic.AtomicInteger(0)

    /** A screen that answers [answer] and counts its prompts, on a clock the test moves. */
    private fun periodGate(answer: Boolean = true, block: suspend (SignatureGate) -> Unit) = runBlocking {
        val gate = SignatureGate(5_000) { now }
        val serving = launch(Dispatchers.Default) {
            gate.serve(probeThen { prompts.incrementAndGet(); answer })
        }
        awaitScreen(gate)
        block(gate)
        serving.cancelAndJoin()
    }

    private fun SignatureGate.approveAsync(approval: SignApproval, scope: String) =
        runBlockingAsync { approve(approval, Any(), scope, prompt) }

    private val fiveMinutes = SignApproval(SignatureGate(), "laptop", identity = "1/0/300", windowMs = 300_000)

    @Test
    fun `within the period the same Key and host sign without asking`() = periodGate { gate ->
        val approval = fiveMinutes.copy(gate = gate)
        assertNull(gate.approveAsync(approval, "login a").await())
        now += 299_999
        assertNull(gate.approveAsync(approval, "login a").await())
        assertEquals(1, prompts.get())
    }

    /** Two Sessions to one server at once: the second request is already queued when the first is approved. */
    @Test
    fun `an approval covers the same Key and host's requests already waiting`() = runBlocking {
        val gate = SignatureGate(5_000) { now }
        val answer = CompletableDeferred<Boolean>()
        val serving = launch(Dispatchers.Default) { gate.serve(probeThen { prompts.incrementAndGet(); answer.await() }) }
        awaitScreen(gate)
        val approval = fiveMinutes.copy(gate = gate)
        val first = gate.approveAsync(approval, "login a")
        while (prompts.get() == 0) delay(5)
        val second = gate.approveAsync(approval, "login a")
        val other = gate.approveAsync(approval, "login b")
        while (gate.waiting < 3) delay(5)
        answer.complete(true)
        assertNull(first.await())
        assertNull(second.await())
        assertNull(other.await())
        assertEquals("one for each host", 2, prompts.get())
        serving.cancelAndJoin()
    }

    @Test
    fun `another host, or the period run out, asks again`() = periodGate { gate ->
        val approval = fiveMinutes.copy(gate = gate)
        assertNull(gate.approveAsync(approval, "login a").await())
        assertNull(gate.approveAsync(approval, "agent a").await())
        assertEquals(2, prompts.get())
        now += 300_000
        assertNull(gate.approveAsync(approval, "login a").await())
        assertEquals(3, prompts.get())
    }

    @Test
    fun `a refusal starts no period`() = periodGate(answer = false) { gate ->
        val approval = fiveMinutes.copy(gate = gate)
        assertEquals(SignRefusal.DECLINED, gate.approveAsync(approval, "login a").await())
        assertEquals(SignRefusal.DECLINED, gate.approveAsync(approval, "login a").await())
        assertEquals(2, prompts.get())
    }

    @Test
    fun `every time asks every time`() = periodGate { gate ->
        val approval = fiveMinutes.copy(gate = gate, windowMs = 0)
        repeat(3) { assertNull(gate.approveAsync(approval, "login a").await()) }
        assertEquals(3, prompts.get())
    }

    @Test
    fun `the screen going off, or a new period, ends every approval`() = periodGate { gate ->
        val approval = fiveMinutes.copy(gate = gate)
        assertNull(gate.approveAsync(approval, "login a").await())
        gate.forgetApprovals()
        assertNull(gate.approveAsync(approval, "login a").await())
        assertEquals(2, prompts.get())
        assertNull(gate.approveAsync(approval.copy(identity = "1/0/900", windowMs = 900_000), "login a").await())
        assertEquals(3, prompts.get())
    }

    @Test
    fun `inside a period no screen is needed`() = runBlocking {
        val gate = SignatureGate(5_000) { now }
        val approval = fiveMinutes.copy(gate = gate)
        val serving = launch(Dispatchers.Default) { gate.serve { true } }
        awaitScreen(gate)
        assertNull(gate.approveAsync(approval, "login a").await())
        serving.cancelAndJoin()
        // The app left the screen: an approved destination still signs, any other cannot ask.
        assertNull(gate.approve(approval, Any(), "login a", prompt))
        assertEquals(SignRefusal.NO_SCREEN, gate.approve(approval, Any(), "login b", prompt))
    }

    @Test
    fun `the prompt says how long it covers`() {
        assertEquals("1 minute", periodText(60_000))
        assertEquals("15 minutes", periodText(900_000))
        assertEquals("1 hour", periodText(3_600_000))
    }
}
