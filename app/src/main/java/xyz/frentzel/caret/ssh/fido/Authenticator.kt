package xyz.frentzel.caret.ssh.fido

import java.io.Closeable
import java.io.IOException

/**
 * The part of CTAP2 Caret uses, so the signing and import logic runs on the JVM against
 * `SoftwareAuthenticator` and on a phone against [YubiKitAuthenticator]. One instance is one open
 * connection to one security key; [close] ends it.
 *
 * Every call blocks, and every failure the authenticator reports is a [FidoException] with its
 * CTAP status code.
 */
interface Authenticator : Closeable {
    /** Whether a FIDO2 PIN is set. Without one, a verify-required key cannot sign. */
    val pinIsSet: Boolean

    /** Whether the key can list its resident credentials (CTAP 2.1 credential management). */
    val supportsCredentialManagement: Boolean

    fun pinRetries(): Int

    /** A PIN token for [permissions] ([PERMISSION_GET_ASSERTION], [PERMISSION_CREDENTIAL_MANAGEMENT]). */
    fun pinToken(pin: CharArray, permissions: Int, rpId: String?): PinToken

    /**
     * Signs [clientDataHash] with the credential [credentialId] of [rpId]. [userPresence] asks for a
     * touch; [pinToken] proves user verification.
     */
    fun getAssertion(
        rpId: String,
        clientDataHash: ByteArray,
        credentialId: ByteArray,
        userPresence: Boolean,
        pinToken: PinToken?,
    ): Assertion

    /** Every resident credential, across all relying parties. Needs a credential-management token. */
    fun residentCredentials(pinToken: PinToken): List<ResidentCredential>

    /** Aborts a call waiting for a touch, from any thread. */
    fun cancel()

    companion object {
        const val PERMISSION_GET_ASSERTION = 0x02
        const val PERMISSION_CREDENTIAL_MANAGEMENT = 0x04
    }
}

/** An opaque PIN/UV token; only the [Authenticator] that issued it can use it. */
class PinToken(internal val bytes: ByteArray) {
    fun wipe() = bytes.fill(0)
}

/** What `authenticatorGetAssertion` returned. */
class Assertion(val authenticatorData: ByteArray, val signature: ByteArray)

/**
 * A resident (discoverable) credential. [publicKey] is the COSE key map (integer labels), as
 * credential management reports it.
 */
class ResidentCredential(
    val rpId: String,
    val credentialId: ByteArray,
    val publicKey: Map<*, *>,
    val userName: String?,
)

/** A CTAP error status from the authenticator. */
class FidoException(val code: Int, message: String = "CTAP error 0x%02x".format(code)) : IOException(message) {
    companion object {
        const val INVALID_CREDENTIAL = 0x22
        const val OPERATION_DENIED = 0x27
        const val KEEPALIVE_CANCEL = 0x2D
        const val NO_CREDENTIALS = 0x2E
        const val USER_ACTION_TIMEOUT = 0x2F
        const val PIN_INVALID = 0x31
        const val PIN_BLOCKED = 0x32
        const val PIN_AUTH_INVALID = 0x33
        const val PIN_AUTH_BLOCKED = 0x34
        const val PIN_NOT_SET = 0x35
        const val PIN_REQUIRED = 0x36
        const val ACTION_TIMEOUT = 0x3A
        const val UP_REQUIRED = 0x3B
        const val UV_BLOCKED = 0x3C
    }
}
