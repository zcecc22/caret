package xyz.frentzel.caret.ssh

import android.hardware.biometrics.BiometricPrompt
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
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import xyz.frentzel.caret.core.crypto.ERROR_NEGATIVE_BUTTON
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefused
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner

private const val SIGN_CONFIRM_TIMEOUT_MS = 60_000L

/** [UNAVAILABLE]: Android couldn't check a fingerprint, being locked after too many tries, or with none set up. */
enum class SignRefusal { NO_SCREEN, DECLINED, TIMED_OUT, CANCELLED, UNAVAILABLE }

/** What a failed prompt's `BIOMETRIC_ERROR_*` code means. Only the user's own Cancel is their refusal. */
internal fun refusalFor(biometricError: Int): SignRefusal = when (biometricError) {
    ERROR_NEGATIVE_BUTTON, BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> SignRefusal.DECLINED
    // Android took the prompt away, as when another app comes to the front.
    BiometricPrompt.BIOMETRIC_ERROR_CANCELED -> SignRefusal.CANCELLED
    BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> SignRefusal.TIMED_OUT
    else -> SignRefusal.UNAVAILABLE
}

/** An [IOException] because sshj's `putSig` only turns that into a clean `UserAuthException`; anything else kills the transport reader thread. */
class SignatureRefused(val reason: SignRefusal) : IOException("Signature refused: $reason")

data class SignPrompt(
    /** The question a fingerprint answers. */
    val title: String,
    /** Who asks. */
    val subtitle: String,
    /** The facts, a line for each, in paragraphs. */
    val description: String? = null,
    /** What the fingerprint unlocks in the security chip, for a Key it guards ([JcaSigner.unlockedPerSignature]). */
    val unlocks: Signature? = null,
) {
    /** All of it, for a screen that shows one text. */
    val text: String get() = listOfNotNull("$title\n$subtitle", description).joinToString("\n\n")
}

/** A Key that asks before every Signature. */
data class SignApproval(val gate: SignatureGate, val keyLabel: String)

/** Tells the user that one request waits for them while Caret is off the screen. */
interface AwayNotice {
    /** False if it can't, or if this Session has one waiting already: the request is refused then. */
    fun begin(): Boolean

    /** Once after each [begin] that returned true. [missed]: nobody opened Caret in time. */
    fun end(missed: Boolean)
}

internal class SignTarget(val owner: Any, val name: String, val log: SignatureLog = SignatureLog.None)

/**
 * The blocking bridge, as in [KeyboardInteractiveGate], between sshj/agent IO threads that need a
 * signature and the foreground biometric prompt. [serve] runs only while MainActivity is started.
 * With no screen, a request with an [AwayNotice] waits for one; any other is refused at once rather
 * than queueing a prompt nobody can see.
 */
class SignatureGate(private val timeoutMs: Long = SIGN_CONFIRM_TIMEOUT_MS) {
    private class Request(val owner: Any, val prompt: SignPrompt) {
        val result = CompletableDeferred<SignRefusal?>()

        /** Completed once there is a screen to ask on. */
        val arrived = CompletableDeferred<Unit>()
    }

    private val screens = AtomicInteger(0)
    private val inbox = Channel<Request>(Channel.UNLIMITED)
    private val pending = ConcurrentHashMap.newKeySet<Request>()

    internal val waiting: Int get() = pending.size

    /** [prompter] approves, declines, or throws [SignatureRefused] with another reason. */
    suspend fun serve(prompter: suspend (SignPrompt) -> Boolean) {
        screens.incrementAndGet()
        pending.forEach { it.arrived.complete(Unit) }
        try {
            for (request in inbox) {
                if (request.result.isCompleted) continue
                coroutineScope {
                    val prompting = launch {
                        val refusal = try {
                            if (prompter(request.prompt)) null else SignRefusal.DECLINED
                        } catch (e: SignatureRefused) {
                            e.reason
                        }
                        // The prompter may swallow cancellation into "not approved"; leaving the
                        // screen must read as CANCELLED, not as the user refusing.
                        ensureActive()
                        request.result.complete(refusal)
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
            // Not one that came as this screen went: it waits for the next.
            pending.filter { it.arrived.isCompleted }.forEach { it.result.complete(SignRefusal.CANCELLED) }
        }
    }

    /**
     * Blocks the calling IO thread. Null means approved. With no screen, [away] says so to the user
     * and the request waits for one, then gets the prompt's full time from there.
     */
    fun confirm(owner: Any, prompt: SignPrompt, away: AwayNotice? = null): SignRefusal? {
        val request = Request(owner, prompt)
        if (screens.get() == 0 && away == null) return SignRefusal.NO_SCREEN
        pending.add(request)
        try {
            if (screens.get() == 0) awaitScreen(request, away)?.let { return it }
            request.arrived.complete(Unit)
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

    /** Null once there is a screen, or the request was cancelled, which [confirm] then finds. */
    private fun awaitScreen(request: Request, away: AwayNotice?): SignRefusal? {
        if (away == null || !away.begin()) return SignRefusal.NO_SCREEN
        var missed = false
        try {
            missed = screens.get() == 0 && runBlocking {
                withTimeoutOrNull(timeoutMs) {
                    select {
                        request.arrived.onAwait { }
                        request.result.onAwait { }
                    }
                }
            } == null
        } finally {
            away.end(missed)
        }
        return if (missed) SignRefusal.TIMED_OUT else null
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
                "Sign In to ${target.name}?", "Requested by Caret", "Key: ${approval.keyLabel}", unlocks = begun,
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

/** The user said no, at either kind of prompt: not a timeout, a Session that ended or a screen that went. */
internal fun Throwable.isUsersRefusal(): Boolean =
    signRefusal() == SignRefusal.DECLINED ||
        generateSequence(this) { it.cause }.take(10).any { it is SecurityKeyRefused && it.byUser }

internal fun Throwable.signRefusal(): SignRefusal? =
    generateSequence(this) { it.cause }.take(10).filterIsInstance<SignatureRefused>().firstOrNull()?.reason
