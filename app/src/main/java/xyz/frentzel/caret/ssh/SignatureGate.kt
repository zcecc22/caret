package xyz.frentzel.caret.ssh

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import xyz.frentzel.caret.ssh.sign.SshSigner

private const val SIGN_CONFIRM_TIMEOUT_MS = 60_000L

enum class SignRefusal { NO_SCREEN, DECLINED, TIMED_OUT, CANCELLED }

/** An [IOException] because sshj's `putSig` only turns that into a clean `UserAuthException`; anything else kills the transport reader thread. */
class SignatureRefused(val reason: SignRefusal) : IOException("Signature refused: $reason")

data class SignPrompt(
    val title: String,
    val subtitle: String,
    /** Only how long an approval lasts: the title and subtitle say the rest. */
    val description: String? = null,
)

/**
 * A Key that asks before signing. [windowMs] above 0 lets one approval cover that Key's later
 * Signatures for the same destination until it runs out ([SignatureGate.approve]); [identity] names
 * the Key for that, and must change whenever the Key or its period does.
 */
data class SignApproval(
    val gate: SignatureGate,
    val keyLabel: String,
    val identity: String = keyLabel,
    val windowMs: Long = 0,
)

internal class SignTarget(val owner: Any, val name: String)

/**
 * The blocking bridge, as in [KeyboardInteractiveGate], between sshj/agent IO threads that need a
 * signature and the foreground biometric prompt. [serve] runs only while MainActivity is started, so
 * with no screen [confirm] refuses at once rather than queueing a prompt nobody can see.
 */
class SignatureGate internal constructor(
    private val timeoutMs: Long,
    /** Milliseconds on a clock that keeps counting while the phone sleeps. */
    private val clock: () -> Long,
) {
    constructor(clock: () -> Long = { System.nanoTime() / 1_000_000 }) : this(SIGN_CONFIRM_TIMEOUT_MS, clock)

    /** Until when (on [clock]) a Key's approval covers a destination, by "identity|scope". */
    private val approvals = ConcurrentHashMap<String, Long>()

    /** What approving a request covers from then on: [key] is "identity|scope", for [windowMs]. */
    private class Cover(val key: String, val windowMs: Long)

    private class Request(val owner: Any, val prompt: SignPrompt, val cover: Cover?) {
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
                // Approved while it waited behind another request for the same Key and destination.
                if (request.cover != null && isApproved(request.cover.key)) {
                    request.result.complete(null)
                    continue
                }
                coroutineScope {
                    val prompting = launch {
                        val approved = prompter(request.prompt)
                        // The prompter may swallow cancellation into "not approved"; leaving the
                        // screen must read as CANCELLED, not as the user refusing.
                        ensureActive()
                        // Before the answer, so the caller's next Signature already finds it.
                        val cover = request.cover?.takeIf { approved && !request.result.isCompleted }
                        if (cover != null) approvals[cover.key] = clock() + cover.windowMs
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
    fun confirm(owner: Any, prompt: SignPrompt): SignRefusal? = ask(Request(owner, prompt, cover = null))

    private fun ask(request: Request): SignRefusal? {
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

    /**
     * [confirm], unless [approval] has a period and the user approved this Key for [scope] (one
     * destination: a login target, or a host asking through Agent Forwarding) within it. A new
     * approval starts the period; a refusal starts nothing. Works with no screen inside a period,
     * which is the point: nothing needs asking.
     */
    fun approve(approval: SignApproval, owner: Any, scope: String, prompt: SignPrompt): SignRefusal? {
        if (approval.windowMs <= 0) return confirm(owner, prompt)
        val key = "${approval.identity}|$scope"
        if (isApproved(key)) return null
        val note = "Approval remains valid for this Host for ${periodText(approval.windowMs)}."
        return ask(Request(owner, prompt.copy(description = note), Cover(key, approval.windowMs)))
    }

    private fun isApproved(key: String): Boolean {
        val until = approvals[key] ?: return false
        if (clock() < until) return true
        approvals.remove(key, until)
        return false
    }

    /** Ends every period at once: the screen went off, so whoever holds the phone next must ask again. */
    fun forgetApprovals() = approvals.clear()

    /** Releases every thread blocked in [confirm] for [owner], so closing a session strands none. */
    fun cancel(owner: Any) {
        pending.filter { it.owner === owner }.forEach { it.result.complete(SignRefusal.CANCELLED) }
    }
}

/** Asks before every signature: once per login attempt, once per agent request. */
internal fun gatedSigner(signer: SshSigner, confirm: () -> SignRefusal?): SshSigner =
    object : SshSigner by signer {
        override fun sign(algorithm: String, data: ByteArray): ByteArray {
            confirm()?.let { throw SignatureRefused(it) }
            return signer.sign(algorithm, data)
        }
    }

internal fun SshSigner.gatedBy(approval: SignApproval?, target: SignTarget): SshSigner =
    if (approval == null) {
        this
    } else {
        gatedSigner(this) {
            val prompt = SignPrompt("Authentication Request", "${target.name} requests Authentication with ${approval.keyLabel}")
            approval.gate.approve(approval, target.owner, "login ${target.name}", prompt)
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

/** "1 minute", "5 minutes", "1 hour". */
internal fun periodText(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes >= 60 && minutes % 60 == 0L -> (minutes / 60).let { if (it == 1L) "1 hour" else "$it hours" }
        minutes == 1L -> "1 minute"
        else -> "$minutes minutes"
    }
}
