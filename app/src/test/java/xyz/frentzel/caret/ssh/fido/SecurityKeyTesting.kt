package xyz.frentzel.caret.ssh.fido

import java.io.Closeable
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

private const val PIN_ATTEMPTS = 8

/**
 * A FIDO2 authenticator in software, enough of one to stand in for a YubiKey: Ed25519 and P-256
 * credentials, signatures over authenticatorData ‖ clientDataHash as CTAP specifies, a PIN with a
 * retry counter, and resident credentials with credProtect level 3 (hidden without the PIN).
 */
class SoftwareAuthenticator(
    var pin: String? = "123456",
    override val supportsCredentialManagement: Boolean = true,
) : Authenticator {
    class Credential(
        val rpId: String,
        val id: ByteArray,
        val type: String,
        val ed25519: Ed25519PrivateKeyParameters?,
        val ec: KeyPair?,
        val resident: Boolean,
        val uvRequired: Boolean,
        val userName: String?,
    ) {
        internal fun publicKey(): SkPublicKey = SkPublicKey(type, publicPoint(), rpId)

        private fun publicPoint(): ByteArray {
            if (ed25519 != null) return ed25519.generatePublicKey().encoded
            val w = (ec!!.public as ECPublicKey).w
            return byteArrayOf(4) + fixed(w.affineX) + fixed(w.affineY)
        }

        fun cose(): Map<Int, Any> {
            val point = publicPoint()
            return if (ed25519 != null) {
                mapOf(1 to 1, 3 to -8, -1 to 6, -2 to point)
            } else {
                mapOf(1 to 2, 3 to -7, -1 to 1, -2 to point.copyOfRange(1, 33), -3 to point.copyOfRange(33, 65))
            }
        }

        fun publicKeyLine(comment: String = "test"): String = publicKey().publicKeyLine(comment)

        /** The private key file, as ssh-keygen would write it for this credential. */
        fun keyFile(flags: Int = defaultFlags()): String = writeSkPrivateKey(publicKey(), flags, id, "test")

        fun skKey(flags: Int = defaultFlags()): SkKey =
            SkKey(checkNotNull(xyz.frentzel.caret.ssh.wire.SshPublicKey.fromLine(publicKeyLine())), id, flags)

        fun defaultFlags(): Int =
            SK_FLAG_USER_PRESENCE or
                (if (uvRequired && !resident) SK_FLAG_USER_VERIFICATION else 0) or
                (if (resident) SK_FLAG_RESIDENT else 0)
    }

    private val random = SecureRandom()
    val credentials = CopyOnWriteArrayList<Credential>()
    private val tokens = CopyOnWriteArrayList<ByteArray>()
    var retries = PIN_ATTEMPTS
    private var counter = 0
    val assertions = AtomicInteger()
    val closes = AtomicInteger()
    val lastFlags = ConcurrentLinkedQueue<Int>()

    /** Set to make [getAssertion] wait, as a key does for a touch, until [cancel] or [touch]. */
    @Volatile var waitForTouch = false
    private val touched = java.util.concurrent.Semaphore(0)

    fun touch() = touched.release()

    fun create(
        type: String,
        rpId: String = "ssh:",
        resident: Boolean = false,
        uvRequired: Boolean = false,
        userName: String? = null,
    ): Credential {
        val id = ByteArray(64).also(random::nextBytes)
        val credential = if (type == SK_ED25519) {
            Credential(rpId, id, type, Ed25519PrivateKeyParameters(random), null, resident, uvRequired, userName)
        } else {
            val ec = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            Credential(rpId, id, type, null, ec, resident, uvRequired, userName)
        }
        credentials += credential
        return credential
    }

    override val pinIsSet: Boolean get() = pin != null

    override fun pinRetries(): Int = retries

    override fun pinToken(pin: CharArray, permissions: Int, rpId: String?): PinToken {
        val expected = this.pin ?: throw FidoException(FidoException.PIN_NOT_SET)
        if (retries == 0) throw FidoException(FidoException.PIN_BLOCKED)
        if (String(pin) != expected) {
            retries--
            throw FidoException(if (retries == 0) FidoException.PIN_BLOCKED else FidoException.PIN_INVALID)
        }
        retries = PIN_ATTEMPTS
        val token = ByteArray(32).also(random::nextBytes)
        tokens += token
        return PinToken(token.copyOf())
    }

    @Volatile private var cancelled = false

    override fun getAssertion(
        rpId: String,
        clientDataHash: ByteArray,
        credentialId: ByteArray,
        userPresence: Boolean,
        pinToken: PinToken?,
    ): Assertion {
        val verified = pinToken != null && tokens.any { it.contentEquals(pinToken.bytes) }
        if (pinToken != null && !verified) throw FidoException(FidoException.PIN_AUTH_INVALID)
        val credential = credentials.firstOrNull { it.rpId == rpId && it.id.contentEquals(credentialId) }
            ?: throw FidoException(FidoException.NO_CREDENTIALS)
        if (credential.uvRequired && !verified) {
            throw FidoException(if (credential.resident) FidoException.NO_CREDENTIALS else FidoException.PIN_REQUIRED)
        }
        if (waitForTouch) {
            while (!touched.tryAcquire(10, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                if (cancelled) throw FidoException(FidoException.KEEPALIVE_CANCEL)
            }
        }
        val flags = (if (userPresence) 0x01 else 0) or (if (verified) 0x04 else 0)
        lastFlags += flags
        val count = ++counter
        val authData = sha256(rpId.toByteArray()) + byteArrayOf(flags.toByte()) +
            byteArrayOf((count ushr 24).toByte(), (count ushr 16).toByte(), (count ushr 8).toByte(), count.toByte())
        val message = authData + clientDataHash
        val signature = if (credential.ed25519 != null) {
            Ed25519Signer().run {
                init(true, credential.ed25519)
                update(message, 0, message.size)
                generateSignature()
            }
        } else {
            Signature.getInstance("SHA256withECDSA").run {
                initSign(credential.ec!!.private)
                update(message)
                sign()
            }
        }
        assertions.incrementAndGet()
        return Assertion(authData, signature)
    }

    override fun residentCredentials(pinToken: PinToken): List<ResidentCredential> {
        if (tokens.none { it.contentEquals(pinToken.bytes) }) throw FidoException(FidoException.PIN_AUTH_INVALID)
        return credentials.filter { it.resident }.map { ResidentCredential(it.rpId, it.id, it.cose(), it.userName) }
    }

    override fun cancel() {
        cancelled = true
    }

    override fun close() {
        closes.incrementAndGet()
        cancelled = false
    }
}

private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

private fun fixed(value: BigInteger): ByteArray {
    val bytes = value.toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
    return ByteArray(32 - bytes.size) + bytes
}

/**
 * A screen for [SecurityKeyGate]: serves it with [authenticator] (or a source that never finds a
 * key, if null) and answers PIN prompts from [pins] in order, cancelling once they run out.
 */
class SecurityKeyScreen(
    val gate: SecurityKeyGate,
    private val authenticator: Authenticator?,
    pins: List<String> = emptyList(),
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pinQueue = ConcurrentLinkedQueue(pins)
    /**
     * The prompts seen, for PIN asks (each one waits for an answer, so none is missed). A short-lived
     * Connect or Touch can come and go before the collector looks: use [connectLabels] for labels.
     */
    val prompts = CopyOnWriteArrayList<SecurityKeyPrompt>()

    /** How many PINs had been asked for, each time a key was. */
    val pinsAskedBeforeConnect = CopyOnWriteArrayList<Int>()

    /** The prompt label each time a key was asked for, read as the gate asks, so never missed. */
    val connectLabels = CopyOnWriteArrayList<String>()

    init {
        scope.launch {
            gate.serve {
                gate.prompt.value?.let { connectLabels += it.label }
                pinsAskedBeforeConnect += prompts.count { it is SecurityKeyPrompt.Pin }
                authenticator ?: kotlinx.coroutines.awaitCancellation()
            }
        }
        scope.launch {
            gate.prompt.filterNotNull().collect { prompt ->
                prompts += prompt
                if (prompt is SecurityKeyPrompt.Pin) {
                    val pin = pinQueue.poll()
                    if (pin == null) gate.cancelPrompt() else gate.submitPin(pin.toCharArray())
                }
            }
        }
        // serve() must be running before a caller asks, or it reads as NO_SCREEN.
        xyz.frentzel.caret.testing.waitFor(message = "gate never served") { gate.isServed }
    }

    override fun close() = scope.cancel()
}
