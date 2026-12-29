package xyz.frentzel.caret.ssh.fido

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import xyz.frentzel.caret.ssh.AwayNotice

private const val SECURITY_KEY_TIMEOUT_MS = 60_000L

enum class SecurityKeyRefusal { NO_SCREEN, CANCELLED, TIMED_OUT }

/**
 * An [IOException], like `SignatureRefused`: sshj's `putSig` turns it into a clean
 * `UserAuthException` instead of killing the transport. [byUser]: they
 * pressed Cancel, where otherwise the Session ended or the screen went.
 */
class SecurityKeyRefused(val reason: SecurityKeyRefusal, val byUser: Boolean = false) : IOException("Security Key: $reason")

/** The key answered, but not with a signature: wrong key, PIN blocked, no PIN set. [message] is for the user. */
class SecurityKeyFailed(message: String, cause: Throwable? = null) : IOException(message, cause)

/** What the screen shows while an operation waits on the user. */
sealed interface SecurityKeyPrompt {
    val label: String

    /** Waiting for a key to be plugged in or tapped. */
    data class Connect(override val label: String) : SecurityKeyPrompt

    /** Connected; the key may want a touch. */
    data class Touch(override val label: String) : SecurityKeyPrompt

    /**
     * The FIDO2 PIN, with [retries] left, or null before a key is connected to say; [wrong] after a rejected attempt. Not a data class: each
     * ask is a new prompt, so a [StateFlow] never folds two equal asks into one.
     */
    class Pin(override val label: String, val retries: Int?, val wrong: Boolean) : SecurityKeyPrompt
}

/**
 * Suspends until a security key is connected; cancelling it stops looking, and closes a key it was
 * just opening ([openOrClose]). Supplied by the screen.
 */
fun interface AuthenticatorSource {
    suspend fun open(): Authenticator
}

/**
 * The blocking bridge between threads that need a security key (sshj's auth thread signing, a
 * resident-key import) and the screen, as [xyz.frentzel.caret.ssh.SignatureGate] is for the
 * fingerprint prompt. MainActivity [serve]s it while started, supplying the USB/NFC discovery and
 * rendering [prompt]. With no screen, [withAuthenticator] waits for one if it has an [AwayNotice],
 * and refuses at once otherwise: a key can't be tapped on a phone nobody is looking at.
 *
 * One operation at a time; a second waits for the first.
 */
class SecurityKeyGate internal constructor(private val timeoutMs: Long) {
    constructor() : this(SECURITY_KEY_TIMEOUT_MS)

    private class Operation(val owner: Any) {
        val cancelled = CompletableDeferred<Unit>()

        /** Set before [cancelled], if the user did it. */
        @Volatile var byUser = false

        @Volatile var authenticator: Authenticator? = null

        @Volatile var pinAnswer: CompletableDeferred<CharArray?>? = null

        fun cancel() {
            cancelled.complete(Unit)
            authenticator?.cancel()
            pinAnswer?.complete(null)
        }
    }

    private val _prompt = MutableStateFlow<SecurityKeyPrompt?>(null)
    val prompt: StateFlow<SecurityKeyPrompt?> = _prompt.asStateFlow()

    @Volatile private var source: AuthenticatorSource? = null

    @Volatile private var current: Operation? = null

    internal val isServed: Boolean get() = source != null

    private val turnLock = ReentrantLock()
    private val turnChanged = turnLock.newCondition()
    private val waiting = CopyOnWriteArrayList<Operation>()

    /** Blocks until no other operation runs, then makes [operation] the current one. False if it was cancelled first. */
    private fun awaitTurn(operation: Operation): Boolean = turnLock.withLock {
        waiting += operation
        try {
            while (current != null && !operation.cancelled.isCompleted) turnChanged.await()
            if (operation.cancelled.isCompleted) return false
            current = operation
            true
        } finally {
            waiting -= operation
        }
    }

    /** Returns once there is a screen, or [operation] was cancelled, which [awaitTurn] then finds. */
    private fun awaitScreen(operation: Operation, away: AwayNotice?) {
        waiting += operation // before the notice, so a cancel meanwhile reaches it
        try {
            if (away == null || !away.begin()) throw SecurityKeyRefused(SecurityKeyRefusal.NO_SCREEN)
            var missed = false
            try {
                missed = turnLock.withLock {
                    var left = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
                    while (source == null && !operation.cancelled.isCompleted && left > 0) left = turnChanged.awaitNanos(left)
                    source == null && !operation.cancelled.isCompleted
                }
            } finally {
                away.end(missed)
            }
            if (missed) throw SecurityKeyRefused(SecurityKeyRefusal.TIMED_OUT)
        } finally {
            waiting -= operation
        }
    }

    private fun endTurn() = turnLock.withLock {
        current = null
        turnChanged.signalAll()
    }

    /** Runs while a screen can show [prompt] and look for keys through [source]. */
    suspend fun serve(source: AuthenticatorSource) {
        turnLock.withLock {
            this.source = source
            turnChanged.signalAll()
        }
        try {
            awaitCancellation()
        } finally {
            if (this.source === source) this.source = null
            current?.cancel()
        }
    }

    /**
     * Blocks the calling thread until a key is connected, then runs [block] with it and closes it.
     * Throws [SecurityKeyRefused] if there is no screen, the user cancels, or nothing is connected
     * in time.
     *
     * [pinFirst] asks for the PIN before looking for the key, and passes it to [block]: over NFC,
     * asking once connected means typing it while holding the key to the phone. It is wiped here
     * afterwards. [away] tells the user when there is no screen, and the operation waits for one.
     */
    fun <T> withAuthenticator(
        owner: Any,
        label: String,
        pinFirst: Boolean = false,
        away: AwayNotice? = null,
        block: (Authenticator, CharArray?) -> T,
    ): T {
        val operation = Operation(owner)
        try {
            if (source == null) awaitScreen(operation, away)
            if (!awaitTurn(operation)) throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
        }
        var pin: CharArray? = null
        try {
            // The screen can have gone while this waited its turn.
            if (source == null) throw SecurityKeyRefused(SecurityKeyRefusal.NO_SCREEN)
            if (pinFirst) {
                pin = askPin(label, retries = null, wrong = false, next = SecurityKeyPrompt.Connect(label))
                    ?: throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
            }
            val source = source ?: throw SecurityKeyRefused(SecurityKeyRefusal.NO_SCREEN)
            _prompt.value = SecurityKeyPrompt.Connect(label)
            val authenticator = connect(source, operation)
            operation.authenticator = authenticator
            // A cancel in between found no key to tell.
            if (operation.cancelled.isCompleted) authenticator.cancel()
            return authenticator.use {
                _prompt.value = SecurityKeyPrompt.Touch(label)
                try {
                    block(it, pin)
                } catch (e: IOException) {
                    // However the key or the block reported it, an operation the user cancelled
                    // failed because they did.
                    if (operation.cancelled.isCompleted && e !is SecurityKeyRefused) {
                        throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
                    }
                    throw e
                }
            }
        } catch (e: SecurityKeyRefused) {
            throw if (operation.byUser) SecurityKeyRefused(e.reason, byUser = true) else e
        } finally {
            pin?.fill('\u0000')
            _prompt.value = null
            endTurn()
        }
    }

    private fun connect(source: AuthenticatorSource, operation: Operation): Authenticator {
        val opened = AtomicReference<Authenticator?>()
        try {
            return runBlocking {
                withTimeoutOrNull(timeoutMs) {
                    coroutineScope {
                        val opening = async { source.open().also(opened::set) }
                        select {
                            opening.onAwait { it }
                            operation.cancelled.onAwait {
                                opening.cancel()
                                throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
                            }
                        }
                    }
                } ?: throw SecurityKeyRefused(SecurityKeyRefusal.TIMED_OUT)
            }
        } catch (e: Throwable) {
            // Connected in the same moment: nobody will use it, and left open it stays claimed.
            opened.get()?.let { runCatching { it.close() } }
            if (e !is InterruptedException) throw e
            Thread.currentThread().interrupt()
            throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
        }
    }

    /**
     * Asks for the FIDO2 PIN, from inside [withAuthenticator], and shows [next] once answered. Null
     * means the user cancelled. The caller wipes the returned array.
     */
    fun askPin(
        label: String,
        retries: Int?,
        wrong: Boolean,
        next: SecurityKeyPrompt = SecurityKeyPrompt.Touch(label),
    ): CharArray? {
        val operation = current ?: return null
        val answer = CompletableDeferred<CharArray?>()
        operation.pinAnswer = answer
        if (operation.cancelled.isCompleted) return null
        _prompt.value = SecurityKeyPrompt.Pin(label, retries, wrong)
        try {
            return runBlocking { withTimeoutOrNull(timeoutMs) { answer.await() } }
                ?: if (operation.cancelled.isCompleted) {
                    null
                } else {
                    throw SecurityKeyRefused(SecurityKeyRefusal.TIMED_OUT)
                }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return null
        } finally {
            operation.pinAnswer = null
            _prompt.value = next
        }
    }

    /** The screen's answer to a [SecurityKeyPrompt.Pin]. The gate's caller wipes it after use. */
    fun submitPin(pin: CharArray) {
        if (current?.pinAnswer?.complete(pin) != true) pin.fill('\u0000')
    }

    /** The screen's Cancel, for whatever prompt is showing. */
    fun cancelPrompt() {
        val operation = current ?: return
        operation.byUser = true
        operation.cancel()
    }

    /** Releases the operations started for [owner], waiting their turn or running, so closing a session strands no thread. */
    fun cancel(owner: Any) {
        turnLock.withLock {
            waiting.filter { it.owner === owner }.forEach { it.cancel() }
            turnChanged.signalAll()
        }
        current?.takeIf { it.owner === owner }?.cancel()
    }
}
