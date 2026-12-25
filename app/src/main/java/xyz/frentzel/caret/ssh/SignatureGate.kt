package xyz.frentzel.caret.ssh

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.io.IOException
import java.security.Signature
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner

private const val SIGN_CONFIRM_TIMEOUT_MS = 60_000L

enum class SignRefusal { NO_SCREEN, DECLINED, TIMED_OUT, CANCELLED }

/** An [IOException] because sshj's `putSig` only turns that into a clean `UserAuthException`; anything else kills the transport reader thread. */
class SignatureRefused(val reason: SignRefusal) : IOException("Signature refused: $reason")

data class SignPrompt(
    val title: String,
    val subtitle: String,
    /** The rest of the request, a line for each fact. */
    val description: String? = null,
    /** What the fingerprint unlocks in the security chip, for a Key it guards ([JcaSigner.unlockedPerSignature]). */
    val unlocks: Signature? = null,
)

/** A Key that asks before every Signature. */
data class SignApproval(val gate: SignatureGate, val keyLabel: String)

internal class SignTarget(val owner: Any, val name: String, val log: SignatureLog = SignatureLog.None)

/**
 * The blocking bridge, as in [KeyboardInteractiveGate], between sshj/agent IO threads that need a
 * signature and the foreground biometric prompt. [serve] runs only while MainActivity is started, so
 * with no screen [confirm] refuses at once rather than queueing a prompt nobody can see.
 */
class SignatureGate(private val timeoutMs: Long = SIGN_CONFIRM_TIMEOUT_MS) {
    private class Request(val owner: Any, val prompt: SignPrompt) {
        val result = CompletableDeferred<SignRefusal?>()
    }

    private val screens = AtomicInteger(0)
    private val inbox = Channel<Request>(Channel.UNLIMITED)
    private val pending = ConcurrentHashMap.newKeySet<Request>()

    internal val waiting: Int get() = pending.size

    suspend fun serve(prompter: suspend (SignPrompt) -> Boolean) {
        screens.incrementAndGet()
        try {
            for (request in inbox) {
                if (request.result.isCompleted) continue
                coroutineScope {
                    val prompting = launch {
                        val approved = prompter(request.prompt)
                        // The prompter may swallow cancellation into "not approved"; leaving the
                        // screen must read as CANCELLED, not as the user refusing.
                        ensureActive()
                        request.result.complete(if (approved) null else SignRefusal.DECLINED)
                    }
                    // Dismissed from here, on serve's (main) thread, not whichever thread completed
                    // the result: cancelling a prompt belongs on the thread that showed it.
                    val dismiss = launch {
                        request.result.join()
                        prompting.cancel()
                    }
                    prompting.join()
                    dismiss.cancel()
                }
            }
        } finally {
            screens.decrementAndGet()
            pending.forEach { it.result.complete(SignRefusal.CANCELLED) }
        }
    }

    /** Blocks the calling IO thread. Null means approved. */
    fun confirm(owner: Any, prompt: SignPrompt): SignRefusal? {
        val request = Request(owner, prompt)
        if (screens.get() == 0) return SignRefusal.NO_SCREEN
        pending.add(request)
        try {
            inbox.trySend(request)
            if (screens.get() == 0) request.result.complete(SignRefusal.NO_SCREEN)
            return runBlocking {
                val answered = withTimeoutOrNull(timeoutMs) { request.result.join() } != null
                if (!answered) request.result.complete(SignRefusal.TIMED_OUT)
                request.result.await()
            }
        } catch (_: InterruptedException) {
            // sshj interrupts its reader thread when the transport dies mid-prompt.
            Thread.currentThread().interrupt()
            return SignRefusal.CANCELLED
        } finally {
            // Unconditionally, or an interrupted caller leaves its prompt on screen with nobody waiting.
            request.result.complete(SignRefusal.CANCELLED)
            pending.remove(request)
        }
    }

    /** Releases every thread blocked in [confirm] for [owner], so closing a session strands none. */
    fun cancel(owner: Any) {
        pending.filter { it.owner === owner }.forEach { it.result.complete(SignRefusal.CANCELLED) }
    }
}

/** The Keystore gave up on a Key for good: a fingerprint was added to the phone, or the last one removed. */
class HardwareKeyLost : IOException(
    "This Key can't be used any more: the phone's fingerprints changed. Delete it and generate a new one.",
)

/**
 * Asks before every signature: once per login attempt, once per agent request. A Key the security
 * chip guards itself is given to [confirm] as the signature to unlock; any other as null.
 */
internal fun gatedSigner(signer: SshSigner, confirm: (Signature?) -> SignRefusal?): SshSigner =
    object : SshSigner by signer {
        override fun sign(algorithm: String, data: ByteArray): ByteArray {
            val guarded = (signer as? JcaSigner)?.takeIf { it.unlockedPerSignature }
            val begun = try {
                guarded?.begin(algorithm)
            } catch (_: KeyPermanentlyInvalidatedException) {
                throw HardwareKeyLost()
            }
            confirm(begun)?.let { throw SignatureRefused(it) }
            return if (begun == null) signer.sign(algorithm, data) else guarded!!.finish(algorithm, begun, data)
        }
    }

internal fun SshSigner.gatedBy(approval: SignApproval?, target: SignTarget): SshSigner =
    if (approval == null) {
        this
    } else {
        gatedSigner(this) { begun ->
            val prompt = SignPrompt(
                "Authentication Request", "${target.name} requests Authentication with ${approval.keyLabel}", unlocks = begun,
            )
            approval.gate.confirm(target.owner, prompt)
        }
    }

internal fun AuthMethod.signApprovalOrNull(): SignApproval? =
    when (this) {
        is AuthMethod.PrivateKey -> signApproval
        is AuthMethod.HardwareKey -> signApproval
        is AuthMethod.Password, is AuthMethod.KeyboardInteractive -> null
    }

internal fun signApprovalsOf(authMethod: AuthMethod, hops: List<ProxyHop>): List<SignApproval> =
    (listOf(authMethod) + hops.map { it.authMethod }).mapNotNull { it.signApprovalOrNull() }

internal fun Throwable.signRefusal(): SignRefusal? =
    generateSequence(this) { it.cause }.take(10).filterIsInstance<SignatureRefused>().firstOrNull()?.reason
