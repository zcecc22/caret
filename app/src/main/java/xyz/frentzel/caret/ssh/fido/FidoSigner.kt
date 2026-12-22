package xyz.frentzel.caret.ssh.fido

import xyz.frentzel.caret.ssh.sign.Der
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.sign.sha256
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader
import xyz.frentzel.caret.ssh.wire.SshWireWriter

/** OpenSSH's `SSH_SK_USER_PRESENCE_REQD`: the key wants a touch. */
internal const val SK_FLAG_USER_PRESENCE = 0x01

/** OpenSSH's `SSH_SK_USER_VERIFICATION_REQD` (`ssh-keygen -O verify-required`): the key wants the PIN. */
internal const val SK_FLAG_USER_VERIFICATION = 0x04

/** OpenSSH's `SSH_SK_RESIDENT_KEY` (`ssh-keygen -O resident`). */
internal const val SK_FLAG_RESIDENT = 0x20

// rpIdHash (32) + flags (1) + signCount (4): the fixed head of WebAuthn authenticator data.
private const val AUTH_DATA_FLAGS_OFFSET = 32
private const val AUTH_DATA_MIN_LENGTH = 37

/**
 * An `sk-*` key as its file describes it: the public key (which names the application, `ssh:`
 * unless `-O application=`), the handle the security key finds its credential by, and the flags
 * (touch, PIN, resident).
 */
class SkKey(val publicKey: SshPublicKey, keyHandle: ByteArray, val flags: Int) {
    init {
        require(publicKey.isSecurityKey && !publicKey.isCertificate) { "not a security key: ${publicKey.type}" }
    }

    private val handle = keyHandle.copyOf()

    val keyHandle: ByteArray get() = handle.copyOf()

    val application: String
        get() = SshWireReader(publicKey.blob).run {
            utf8()
            if (publicKey.type == SK_ECDSA) string()
            string()
            utf8()
        }
}

/**
 * Signs as an `sk-*` key on a FIDO2 security key, through [gate]: sends the data's SHA-256, the
 * client-data hash, as CTAP expects, and builds the OpenSSH signature from what the key reports
 * (signature, flags, counter).
 *
 * The PIN is asked for when the key file says verify-required, and also when the key turns out to
 * need one (see [wantsPin]). It's never kept: each signature asks again.
 */
class FidoSigner(
    private val gate: SecurityKeyGate,
    private val label: String,
    private val owner: Any,
    private val key: SkKey,
) : SshSigner {
    override val publicKey: SshPublicKey get() = key.publicKey

    override val algorithms: List<String> = listOf(key.publicKey.type)

    override fun sign(algorithm: String, data: ByteArray): ByteArray {
        require(algorithm == key.publicKey.type) { "${key.publicKey.type} cannot sign $algorithm" }
        val result = gate.withAuthenticator(owner, label) { authenticator -> sign(authenticator, sha256(data)) }
        val signature = if (algorithm == SK_ECDSA) Der.toSshEcdsa(result.signature) else result.signature
        return SshWireWriter().string(algorithm).string(signature).byte(result.flags).uint32(result.counter).bytes()
    }

    private fun sign(authenticator: Authenticator, clientDataHash: ByteArray): SkSignature {
        val flags = key.flags
        val userPresence = flags and SK_FLAG_USER_PRESENCE != 0
        var pinToken: PinToken? =
            if (flags and SK_FLAG_USER_VERIFICATION != 0) pinToken(authenticator) else null
        try {
            val assertion = try {
                authenticator.assert(clientDataHash, userPresence, pinToken)
            } catch (e: FidoException) {
                if (pinToken != null || !wantsPin(e, flags, authenticator)) throw e
                pinToken = pinToken(authenticator)
                authenticator.assert(clientDataHash, userPresence, pinToken)
            }
            return signatureData(assertion)
        } catch (e: FidoException) {
            throw describe(e)
        } finally {
            pinToken?.wipe()
        }
    }

    /**
     * A key that asks for the PIN only once it has been tried: PIN_REQUIRED, or NO_CREDENTIALS from a
     * resident key at credProtect level 3, which hides itself from a request without user
     * verification. `ssh-keygen -K` would have set the verify-required flag for that one, but
     * yubikit's credential management doesn't report credProtect, so a downloaded key can't.
     */
    private fun wantsPin(e: FidoException, flags: Int, authenticator: Authenticator): Boolean =
        e.code == FidoException.PIN_REQUIRED ||
            (e.code == FidoException.NO_CREDENTIALS && flags and SK_FLAG_RESIDENT != 0 && authenticator.pinIsSet)

    private fun Authenticator.assert(clientDataHash: ByteArray, userPresence: Boolean, pinToken: PinToken?) =
        getAssertion(key.application, clientDataHash, key.keyHandle, userPresence, pinToken)

    private fun pinToken(authenticator: Authenticator): PinToken =
        obtainPinToken(gate, authenticator, label, Authenticator.PERMISSION_GET_ASSERTION, key.application)
}

/**
 * Asks for the PIN until the key accepts it, the user cancels, or the key blocks it. Each attempt's
 * PIN is wiped as soon as the key has seen it.
 */
internal fun obtainPinToken(
    gate: SecurityKeyGate,
    authenticator: Authenticator,
    label: String,
    permissions: Int,
    rpId: String?,
): PinToken {
    if (!authenticator.pinIsSet) {
        throw SecurityKeyFailed("This security key has no PIN set. Set one with ssh-keygen or the YubiKey Manager first.")
    }
    var wrong = false
    while (true) {
        val retries = authenticator.pinRetries()
        if (retries == 0) throw describe(FidoException(FidoException.PIN_BLOCKED))
        val pin = gate.askPin(label, retries, wrong) ?: throw SecurityKeyRefused(SecurityKeyRefusal.CANCELLED)
        try {
            return authenticator.pinToken(pin, permissions, rpId)
        } catch (e: FidoException) {
            if (e.code != FidoException.PIN_INVALID) throw describe(e)
            wrong = true
        } finally {
            pin.fill('\u0000')
        }
    }
}

/** What the security key reported: its flags, its signature counter, and the signature (DER for ECDSA). */
internal class SkSignature(val flags: Int, val counter: Long, val signature: ByteArray)

internal fun signatureData(assertion: Assertion): SkSignature {
    val data = assertion.authenticatorData
    if (data.size < AUTH_DATA_MIN_LENGTH) {
        throw SecurityKeyFailed("The security key returned a malformed answer (${data.size} bytes of authenticator data).")
    }
    var counter = 0L
    for (i in AUTH_DATA_FLAGS_OFFSET + 1 until AUTH_DATA_MIN_LENGTH) counter = (counter shl 8) or (data[i].toLong() and 0xFF)
    return SkSignature(data[AUTH_DATA_FLAGS_OFFSET].toInt() and 0xFF, counter, assertion.signature)
}

/** A CTAP status, in words for the connection error line. */
internal fun describe(e: FidoException): SecurityKeyFailed {
    val message = when (e.code) {
        FidoException.NO_CREDENTIALS, FidoException.INVALID_CREDENTIAL ->
            "This key isn't on that security key. Is it the right YubiKey?"
        FidoException.PIN_BLOCKED ->
            "The security key's PIN is blocked after too many wrong attempts. Reset its FIDO application to use it again."
        FidoException.PIN_AUTH_BLOCKED ->
            "Too many wrong PINs in a row. Unplug the security key or tap it again, then retry."
        FidoException.UV_BLOCKED -> "The security key's user verification is blocked."
        FidoException.PIN_NOT_SET -> "This security key has no PIN set."
        FidoException.PIN_REQUIRED -> "The security key wants its PIN."
        FidoException.USER_ACTION_TIMEOUT, FidoException.ACTION_TIMEOUT -> "The security key wasn't touched in time."
        FidoException.OPERATION_DENIED -> "The security key refused to sign."
        FidoException.KEEPALIVE_CANCEL -> "Signing with the security key was cancelled."
        else -> "The security key failed: ${e.message}"
    }
    return SecurityKeyFailed(message, e)
}
