package xyz.frentzel.caret.ssh.fido

import xyz.frentzel.caret.ssh.publicKeyComment

// COSE key labels and values (RFC 9053) for the two key types OpenSSH supports.
private const val COSE_KTY = 1
private const val COSE_CRV = -1
private const val COSE_X = -2
private const val COSE_Y = -3
private const val KTY_OKP = 1
private const val KTY_EC2 = 2
private const val CRV_P256 = 1
private const val CRV_ED25519 = 6
private const val COORDINATE_LENGTH = 32
private const val UNCOMPRESSED_POINT = 0x04

/** The prefix OpenSSH gives every application it registers: `ssh:` or `ssh:<name>`. */
private const val SSH_APPLICATION_PREFIX = "ssh:"

/** One resident SSH key found on a security key, ready to save like an imported key file. */
class ResidentKey(
    val application: String,
    val userName: String?,
    val type: String,
    /** The OpenSSH private key file (key handle only; no secret leaves the security key). */
    val privateKeyText: String,
    val publicKeyLine: String,
)

/**
 * Downloads the resident SSH keys from a security key, like `ssh-keygen -K`. Needs the FIDO2 PIN
 * (credential management always does) and a key with CTAP 2.1 credential management.
 */
fun downloadResidentKeys(gate: SecurityKeyGate, label: String): List<ResidentKey> {
    val owner = Any()
    return gate.withAuthenticator(owner, label, pinFirst = true) { authenticator, pin ->
        if (!authenticator.supportsCredentialManagement) {
            throw SecurityKeyFailed("This Security Key can't list the Keys stored on it: that needs FIDO 2.1 Credential management.")
        }
        val token = obtainPinToken(gate, authenticator, label, Authenticator.PERMISSION_CREDENTIAL_MANAGEMENT, null, pin)
        try {
            authenticator.residentCredentials(token).mapNotNull(::residentKeyOf)
        } catch (e: FidoException) {
            throw describe(e)
        } finally {
            token.wipe()
        }
    }
}

/**
 * Null for a credential that isn't an SSH key (a website passkey) or has a key type OpenSSH
 * doesn't use. The flags are what `ssh-keygen -K` writes, less verify-required: yubikit doesn't
 * report credProtect, and [FidoSigner] asks for the PIN when the key turns out to want it.
 */
internal fun residentKeyOf(credential: ResidentCredential): ResidentKey? {
    if (!credential.rpId.startsWith(SSH_APPLICATION_PREFIX)) return null
    val publicKey = skPublicKeyOf(credential.publicKey, credential.rpId) ?: return null
    val comment = publicKeyComment(credential.userName?.takeIf { it.isNotBlank() } ?: credential.rpId)
    return ResidentKey(
        application = credential.rpId,
        userName = credential.userName,
        type = publicKey.type,
        privateKeyText = writeSkPrivateKey(publicKey, SK_FLAG_USER_PRESENCE or SK_FLAG_RESIDENT, credential.credentialId, comment),
        publicKeyLine = publicKey.publicKeyLine(comment),
    )
}

internal fun skPublicKeyOf(cose: Map<*, *>, application: String): SkPublicKey? {
    val kty = (cose[COSE_KTY] as? Number)?.toInt()
    val crv = (cose[COSE_CRV] as? Number)?.toInt()
    val x = cose[COSE_X] as? ByteArray ?: return null
    return when {
        kty == KTY_OKP && crv == CRV_ED25519 && x.size == COORDINATE_LENGTH -> SkPublicKey(SK_ED25519, x, application)
        kty == KTY_EC2 && crv == CRV_P256 -> {
            val y = cose[COSE_Y] as? ByteArray ?: return null
            if (x.size != COORDINATE_LENGTH || y.size != COORDINATE_LENGTH) return null
            SkPublicKey(SK_ECDSA, byteArrayOf(UNCOMPRESSED_POINT.toByte()) + x + y, application)
        }
        else -> null
    }
}
