package xyz.frentzel.caret.core.db.entities

import xyz.frentzel.caret.core.crypto.CredentialType

/**
 * Keyboard-interactive stores nothing; the server prompts live at connect time.
 *
 * [keystoreAlias] records which Keystore alias sealed the secret, because a credential sealed under
 * a biometric alias needs a successful prompt to unseal and one under `vault_default` does not.
 */
data class CredentialEntity(
    /** 0 until inserted: the database assigns it. */
    val id: Long = 0,
    val type: String,
    val label: String?,
    val keystoreAlias: String?,
    val secretIv: ByteArray?,
    val secretCiphertext: ByteArray?,
    val passphraseIv: ByteArray?,
    val passphraseCiphertext: ByteArray?,
    val publicKeyText: String?,
    val createdAt: Long,
    /** The `-cert.pub` text alongside a private key, if the user picked one - not secret, so plain text, not through the vault. */
    val certificate: String? = null,
    val confirmEachSignature: Boolean = false,
    /** With [confirmEachSignature]: how long one approval covers a destination; 0 asks every time. */
    val signaturePeriodSeconds: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CredentialEntity) return false
        return id == other.id &&
                type == other.type &&
                label == other.label &&
                keystoreAlias == other.keystoreAlias &&
                secretIv.contentEquals(other.secretIv) &&
                secretCiphertext.contentEquals(other.secretCiphertext) &&
                passphraseIv.contentEquals(other.passphraseIv) &&
                passphraseCiphertext.contentEquals(other.passphraseCiphertext) &&
                publicKeyText == other.publicKeyText &&
                createdAt == other.createdAt &&
                certificate == other.certificate &&
                confirmEachSignature == other.confirmEachSignature &&
                signaturePeriodSeconds == other.signaturePeriodSeconds
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + (label?.hashCode() ?: 0)
        result = 31 * result + (keystoreAlias?.hashCode() ?: 0)
        result = 31 * result + (secretIv?.contentHashCode() ?: 0)
        result = 31 * result + (secretCiphertext?.contentHashCode() ?: 0)
        result = 31 * result + (passphraseIv?.contentHashCode() ?: 0)
        result = 31 * result + (passphraseCiphertext?.contentHashCode() ?: 0)
        result = 31 * result + (publicKeyText?.hashCode() ?: 0)
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + (certificate?.hashCode() ?: 0)
        result = 31 * result + confirmEachSignature.hashCode()
        result = 31 * result + signaturePeriodSeconds
        return result
    }
}

internal fun credentialLabel(entity: CredentialEntity): String =
    entity.label ?: "${entity.type.lowercase().replace('_', ' ')} Credential #${entity.id}"

internal fun CredentialEntity.isSshKey(): Boolean =
    type == CredentialType.PRIVATE_KEY.name || type == CredentialType.HARDWARE_KEY.name

/** An `sk-*` key on a FIDO2 security key, saved as a [CredentialType.PRIVATE_KEY] (its file holds only the key handle). */
internal fun CredentialEntity.isSecurityKey(): Boolean =
    type == CredentialType.PRIVATE_KEY.name && xyz.frentzel.caret.ssh.isSecurityKey(publicKeyText)
