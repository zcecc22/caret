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
import android.hardware.biometrics.BiometricPrompt
import xyz.frentzel.caret.core.crypto.ERROR_NEGATIVE_BUTTON
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.FakeAwayNotice
import xyz.frentzel.caret.testing.waitFor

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

    /** Only the user's own Cancel is a refusal: "You refused the Signature" was also shown for a locked sensor. */
    @Test
    fun aPromptThatFailedIsNotTheUsersRefusal() = runBlocking {
        val gate = SignatureGate()
        val expected = mapOf(
            ERROR_NEGATIVE_BUTTON to SignRefusal.DECLINED,
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED to SignRefusal.DECLINED,
            BiometricPrompt.BIOMETRIC_ERROR_CANCELED to SignRefusal.CANCELLED,
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT to SignRefusal.TIMED_OUT,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT to SignRefusal.UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT to SignRefusal.UNAVAILABLE,
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS to SignRefusal.UNAVAILABLE,
        )
        val errors = expected.keys.iterator()
        val serving = launch(Dispatchers.Default) { gate.serve(probeThen { throw SignatureRefused(refusalFor(errors.next())) }) }
        awaitScreen(gate)
        assertEquals(expected.values.toList(), expected.map { confirmAsync(gate).await() })
        serving.cancelAndJoin()
    }

    @Test
    fun unansweredPromptTimesOut() = runBlocking {
        val gate = SignatureGate(timeoutMs = 100)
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

    @Test
    fun `the same request asks every time`() = runBlocking {
        val gate = SignatureGate()
        val asked = java.util.concurrent.atomic.AtomicInteger(0)
        val serving = launch(Dispatchers.Default) { gate.serve(probeThen { asked.incrementAndGet(); true }) }
        awaitScreen(gate)
        val signer = FakeSigner().gatedBy(SignApproval(gate, "laptop"), SignTarget(Any(), "alice@nas:22"))
        repeat(3) { runBlockingAsync { signer.sign("ssh-ed25519", byteArrayOf(1)) }.await() }
        assertEquals(3, asked.get())
        serving.cancelAndJoin()
    }

    @Test
    fun `a Key the security chip guards signs with exactly what the prompt unlocked`() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val guarded = JcaSigner(pair.private, SshPublicKey.of(pair.public), unlockedPerSignature = true)
        val unlocked = mutableListOf<java.security.Signature?>()
        val gated = gatedSigner(guarded) { unlocked += it; null }
        repeat(2) {
            val blob = gated.sign("ecdsa-sha2-nistp256", byteArrayOf(1))
            assertTrue(xyz.frentzel.caret.ssh.sign.verifySshSignature(guarded.publicKey, byteArrayOf(1), blob))
        }
        assertEquals(2, unlocked.filterNotNull().distinctBy { System.identityHashCode(it) }.size)
        // The prompt's own signature is the one used: spoil it, and what comes out is wrong.
        val spoiled = gatedSigner(guarded) { it!!.update(9); null }.sign("ecdsa-sha2-nistp256", byteArrayOf(1))
        assertTrue(!xyz.frentzel.caret.ssh.sign.verifySshSignature(guarded.publicKey, byteArrayOf(1), spoiled))
        assertThrows(SignatureRefused::class.java) {
            gatedSigner(guarded) { SignRefusal.DECLINED }.sign("ecdsa-sha2-nistp256", byteArrayOf(1))
        }
    }

    @Test
    fun `any other Key has nothing for the prompt to unlock`() {
        var unlocks: Any? = "not asked"
        gatedSigner(FakeSigner()) { unlocks = it; null }.sign("ssh-ed25519", byteArrayOf(1))
        assertNull(unlocks)
    }

    @Test
    fun `a request made off the screen waits for Caret to open, then asks`() = runBlocking {
        val gate = SignatureGate()
        val notice = FakeAwayNotice()
        val asked = java.util.concurrent.CopyOnWriteArrayList<SignPrompt>()
        val waiting = runBlockingAsync { gate.confirm(Any(), prompt, notice) }
        waitFor(message = "no notice") { notice.events.isNotEmpty() }
        assertEquals("signed before anyone was asked", true, waiting.isActive)
        val serving = launch(Dispatchers.Default) { gate.serve { asked += it; true } }
        assertNull(withTimeout(5_000) { waiting.await() })
        assertEquals(listOf(prompt), asked.toList())
        assertEquals(listOf("begin", "end"), notice.events.toList())
        serving.cancelAndJoin()
    }

    @Test
    fun `opening Caret approves nothing by itself`() = runBlocking {
        val gate = SignatureGate()
        val notice = FakeAwayNotice()
        val waiting = runBlockingAsync { gate.confirm(Any(), prompt, notice) }
        waitFor(message = "no notice") { notice.events.isNotEmpty() }
        val serving = launch(Dispatchers.Default) { gate.serve { false } }
        assertEquals(SignRefusal.DECLINED, withTimeout(5_000) { waiting.await() })
        serving.cancelAndJoin()
    }

    @Test
    fun `a request nobody comes for is refused, and never asked later`() = runBlocking {
        val gate = SignatureGate(timeoutMs = 100)
        val notice = FakeAwayNotice()
        assertEquals(SignRefusal.TIMED_OUT, runBlockingAsync { gate.confirm(Any(), prompt, notice) }.await())
        assertEquals(listOf("begin", "missed"), notice.events.toList())
        val asked = java.util.concurrent.CopyOnWriteArrayList<SignPrompt>()
        val serving = launch(Dispatchers.Default) { gate.serve { asked += it; true } }
        while (gate.confirm(Any(), SignPrompt("later", "")) == SignRefusal.NO_SCREEN) delay(5)
        assertEquals(listOf("later"), asked.map { it.title })
        serving.cancelAndJoin()
    }

    @Test
    fun `closing the Session ends a request that waits for the screen`() = runBlocking {
        val gate = SignatureGate()
        val owner = Any()
        // Cancelled as early as it can be: while the user is only just being told.
        val notice = FakeAwayNotice { gate.cancel(owner) }
        assertEquals(SignRefusal.CANCELLED, withTimeout(5_000) { runBlockingAsync { gate.confirm(owner, prompt, notice) }.await() })
        assertEquals(listOf("begin", "end"), notice.events.toList())
        assertEquals(0, gate.waiting)
    }

    @Test
    fun `a request that can't be announced is refused at once`() {
        val notice = FakeAwayNotice(accepts = false)
        val gate = SignatureGate()
        assertEquals(SignRefusal.NO_SCREEN, gate.confirm(Any(), prompt, notice))
        assertEquals(listOf("begin"), notice.events.toList())
        assertEquals(0, gate.waiting)
    }
}
