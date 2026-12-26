package xyz.frentzel.caret.core.crypto

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import android.util.Log
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SecurityKeyAccess
import xyz.frentzel.caret.ssh.SignApproval
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.deleteHardwareKey
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.hardwareKeyState
import xyz.frentzel.caret.ssh.isSecurityKey

private const val TAG = "CredentialVault"

/**
 * Whether the row holds what it needs to sign in. Nothing in Caret creates a password or key row
 * without its sealed secret, but a damaged or hand-edited database could hold one, and it should fail
 * with a message rather than an NPE. Keyboard-interactive has no secret by design and is always ready.
 */
internal fun CredentialEntity.hasSealedSecret(): Boolean =
    when (CredentialType.valueOf(type)) {
        CredentialType.KEYBOARD_INTERACTIVE -> true
        CredentialType.HARDWARE_KEY -> keystoreAlias != null
        CredentialType.PASSWORD, CredentialType.PRIVATE_KEY -> keystoreAlias != null && secretIv != null && secretCiphertext != null
    }

/**
 * The one place that turns a CredentialEntity row into a live [AuthMethod] and back, so host and
 * home don't each reimplement "which alias, when does biometric run, how do the two secret fields
 * map onto a credential type". Not a repository layer over the database in general - `CredentialDao` is
 * used directly everywhere else; this exists because sealing/unsealing is one job split across
 * [VaultCrypto], [BiometricGate] and [KeyboardInteractiveGate].
 */
open class CredentialVault(
    private val vaultCrypto: VaultCrypto,
    private val credentialDao: CredentialDao,
    private val biometricGate: BiometricGate,
    private val keyboardInteractiveGate: KeyboardInteractiveGate,
    private val signatureGate: SignatureGate,
    private val securityKeyGate: SecurityKeyGate = SecurityKeyGate(),
    /** Whether the phone can ask for a fingerprint: a new Key confirms its Signatures if so. */
    private val canConfirm: () -> Boolean = { true },
) {
    /** [type]/[publicKeyText] only - no secret material, so this needs no [VaultCrypto]/biometric round trip. */
    data class CredentialSummary(
        val type: CredentialType,
        val publicKeyText: String?,
        /** False for a row with no sealed secret (a damaged or hand-edited database) - see [hasSealedSecret]. */
        val hasStoredSecret: Boolean,
        val requireBiometric: Boolean,
        val certificate: String?,
    )

    /**
     * Lets the edit-host screen know what kind of credential a host already has without decrypting it.
     * Without this, reopening an edit screen showed the "Password" radio regardless of the host's
     * actual stored auth method.
     */
    suspend fun describe(credentialId: Long): CredentialSummary? {
        val credential = credentialDao.getById(credentialId) ?: return null
        return CredentialSummary(
            CredentialType.valueOf(credential.type),
            credential.publicKeyText,
            credential.hasSealedSecret(),
            VaultAliasPolicy.isBiometricAlias(credential.keystoreAlias),
            credential.certificate,
        )
    }

    /** Updates only the plaintext `certificate` column - no re-seal, since it never went through [VaultCrypto]. */
    suspend fun setCertificate(credentialId: Long, certificate: String?) {
        credentialDao.setCertificate(credentialId, certificate)
    }

    suspend fun storePassword(
        password: String,
        label: String?,
        requireBiometric: Boolean,
        activity: ComponentActivity?
    ): Long {
        val alias = aliasFor(requireBiometric)
        val sealed = encrypt(alias, password, activity)
        return credentialDao.insert(
            CredentialEntity(
                type = CredentialType.PASSWORD.name,
                label = label,
                keystoreAlias = alias,
                secretIv = sealed.iv,
                secretCiphertext = sealed.ciphertext,
                passphraseIv = null,
                passphraseCiphertext = null,
                publicKeyText = null,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun storePrivateKey(
        privateKeyPem: String,
        passphrase: String?,
        publicKeyText: String,
        label: String?,
        requireBiometric: Boolean,
        activity: ComponentActivity?,
        certificate: String? = null,
    ): Long {
        val alias = aliasFor(requireBiometric)
        val sealedKey = encrypt(alias, privateKeyPem, activity)
        val sealedPassphrase = passphrase?.let { encrypt(alias, it, activity) }
        return credentialDao.insert(
            CredentialEntity(
                type = CredentialType.PRIVATE_KEY.name,
                label = label,
                keystoreAlias = alias,
                secretIv = sealedKey.iv,
                secretCiphertext = sealedKey.ciphertext,
                passphraseIv = sealedPassphrase?.iv,
                passphraseCiphertext = sealedPassphrase?.ciphertext,
                publicKeyText = publicKeyText,
                createdAt = System.currentTimeMillis(),
                certificate = certificate,
                // A Security Key asks for a touch instead.
                confirmEachSignature = !isSecurityKey(publicKeyText) && canConfirm(),
            ),
        )
    }

    suspend fun storeHardwareKey(alias: String, publicKeyText: String, label: String?): Long =
        try {
            credentialDao.insert(
                CredentialEntity(
                    type = CredentialType.HARDWARE_KEY.name,
                    label = label,
                    keystoreAlias = alias,
                    secretIv = null,
                    secretCiphertext = null,
                    passphraseIv = null,
                    passphraseCiphertext = null,
                    publicKeyText = publicKeyText,
                    createdAt = System.currentTimeMillis(),
                    confirmEachSignature = canConfirm(),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            deleteHardwareKey(alias)
            throw e
        }

    /** No secret to seal - the server prompts live at connect time via [KeyboardInteractiveGate]. */
    suspend fun storeKeyboardInteractive(label: String?): Long =
        credentialDao.insert(
            CredentialEntity(
                type = CredentialType.KEYBOARD_INTERACTIVE.name,
                label = label,
                keystoreAlias = null,
                secretIv = null,
                secretCiphertext = null,
                passphraseIv = null,
                passphraseCiphertext = null,
                publicKeyText = null,
                createdAt = System.currentTimeMillis(),
            ),
        )

    /**
     * [activity] is required only if the credential was sealed under
     * [VaultCrypto.ALIAS_BIOMETRIC_WINDOWED] - a `null` activity refuses immediately with a clear
     * message, before any Keystore call is even attempted, so a caller without a screen can
     * never silently decrypt a biometric-gated credential merely because some other, foreground part of
     * the app happened to open the [VaultCrypto.ALIAS_BIOMETRIC_WINDOWED] window a moment earlier: see
     * [decryptWindowed].
     */
    open suspend fun resolve(
        credentialId: Long,
        activity: ComponentActivity?,
    ): AuthMethod {
        val credential = credentialDao.getById(credentialId) ?: error("No credential $credentialId")
        // Before the `!!`s below, which a secret-less imported row would otherwise turn into a bare
        // NPE at connect time.
        if (!credential.hasSealedSecret()) {
            if (credential.type == CredentialType.HARDWARE_KEY.name) {
                error(
                    "The Hardware Key \"${credentialLabel(credential)}\" was tied to another phone's hardware and can't be moved. " +
                            "Delete it and generate a new one.",
                )
            }
            error(
                "This Credential has no stored Password or Key. " +
                        "Edit the server and enter its Password or Key again.",
            )
        }
        return when (CredentialType.valueOf(credential.type)) {
            CredentialType.PASSWORD -> {
                val password = decrypt(
                    credential.keystoreAlias!!,
                    credential.secretIv!!,
                    credential.secretCiphertext!!,
                    activity
                )
                AuthMethod.Password(password)
            }

            CredentialType.PRIVATE_KEY -> {
                val alias = credential.keystoreAlias!!
                val pem =
                    decrypt(alias, credential.secretIv!!, credential.secretCiphertext!!, activity)
                val passphrase =
                    if (credential.passphraseIv != null && credential.passphraseCiphertext != null) {
                        decrypt(
                            alias,
                            credential.passphraseIv,
                            credential.passphraseCiphertext,
                            activity
                        )
                    } else {
                        null
                    }
                if (isSecurityKey(credential.publicKeyText)) {
                    // The touch on the security key is the confirmation: no fingerprint prompt as well.
                    AuthMethod.PrivateKey(
                        pem, passphrase, credential.certificate,
                        securityKey = SecurityKeyAccess(securityKeyGate, credentialLabel(credential)),
                    )
                } else {
                    AuthMethod.PrivateKey(pem, passphrase, credential.certificate, signApprovalFor(credential))
                }
            }

            CredentialType.KEYBOARD_INTERACTIVE -> AuthMethod.KeyboardInteractive(
                keyboardInteractiveGate.newPrompter()
            )

            CredentialType.HARDWARE_KEY -> {
                // Whatever the switch says: without the prompt the security chip would refuse to sign.
                val guarded = runCatching { hardwareKeyState(credential.keystoreAlias!!) }.getOrNull()?.needsFingerprint == true
                AuthMethod.HardwareKey(
                    credential.keystoreAlias!!, credentialLabel(credential),
                    signApprovalFor(if (guarded) credential.copy(confirmEachSignature = true) else credential),
                )
            }
        }
    }

    private fun signApprovalFor(credential: CredentialEntity): SignApproval? =
        if (credential.confirmEachSignature) SignApproval(signatureGate, credentialLabel(credential)) else null

    /** Every biometric-gated credential is sealed under the windowed alias - see VaultAliasPolicy.aliasForNewCredential. */
    private fun aliasFor(requireBiometric: Boolean): String {
        val alias = VaultAliasPolicy.aliasForNewCredential(requireBiometric)
        vaultCrypto.ensureKey(alias, requireBiometric)
        return alias
    }

    /**
     * [alias] is [VaultCrypto.ALIAS_DEFAULT] or `VaultCrypto.ALIAS_BIOMETRIC_WINDOWED`. The windowed
     * alias tries the plain path first: a window opened by an earlier prompt in the
     * same save or connect removes the second prompt for a private key and its passphrase. Only
     * `UserNotAuthenticatedException` falls back to [BiometricGate].
     *
     * That fallback prompts bare and retries the seal, instead of authenticating a pre-built `Cipher`,
     * because a time-bound key will not initialise before the user
     * authenticates - the throw comes from [VaultCrypto.newEncryptCipher], never `doFinal`. Building a
     * cipher inside the handler raises the same exception again, which left the prompt unreachable when
     * it shipped that way.
     *
     * [activity] is required before the Keystore is touched, as in [decryptWindowed].
     */
    private suspend fun encrypt(
        alias: String,
        plaintext: String,
        activity: ComponentActivity?
    ): SealedBox {
        val bytes = plaintext.toByteArray(Charsets.UTF_8)
        if (!VaultAliasPolicy.isBiometricAlias(alias)) {
            return withContext(Dispatchers.IO) { vaultCrypto.seal(alias, bytes) }
        }
        val promptActivity =
            activity ?: error("A biometric-protected credential needs an activity to prompt from")
        suspend fun sealPrompting(): SealedBox =
            try {
                withContext(Dispatchers.IO) { vaultCrypto.seal(alias, bytes) }
            } catch (e: UserNotAuthenticatedException) {
                biometricGate.authenticate(promptActivity, "Unlock Vault to save Credential")
                withContext(Dispatchers.IO) { vaultCrypto.seal(alias, bytes) }
            }
        return try {
            sealPrompting()
        } catch (e: KeyPermanentlyInvalidatedException) {
            // Enrolling a new fingerprint invalidates a biometric-bound key for good. ensureKey()
            // only checks the alias exists, so without this every later save failed too, including
            // the re-entry the unlock error tells the user to do.
            Log.w(TAG, "biometric vault key was invalidated; generating a new one", e)
            withContext(Dispatchers.IO) { vaultCrypto.recreateKey(alias, requireBiometric = true) }
            sealPrompting()
        }
    }

    private suspend fun decrypt(
        alias: String,
        iv: ByteArray,
        ciphertext: ByteArray,
        activity: ComponentActivity?
    ): String {
        val sealed = SealedBox(iv, ciphertext)
        val plaintext =
            if (VaultAliasPolicy.isBiometricAlias(alias)) {
                decryptWindowed(alias, sealed, activity)
            } else {
                withContext(Dispatchers.IO) { vaultCrypto.open(alias, sealed) }
            }
        return plaintext.toString(Charsets.UTF_8)
    }

    /**
     * The windowed alias's fast path. [activity] is checked, and the call refused, before the Keystore
     * is touched at all; whether or not the window happens to be open. Otherwise a background trigger
     * could succeed here purely on timing, because some unrelated foreground operation opened the
     * window moments earlier, and silently decrypt a biometric credential it was never entitled to.
     *
     * A time-bound key cannot be bound to a `CryptoObject`: VaultCrypto.newDecryptCipher throws the
     * same `UserNotAuthenticatedException` that got here. So prompt first, then retry the open.
     */
    private suspend fun decryptWindowed(
        alias: String,
        sealed: SealedBox,
        activity: ComponentActivity?
    ): ByteArray {
        if (activity == null) error("A biometric-protected credential needs an activity to prompt from")
        return try {
            withContext(Dispatchers.IO) { vaultCrypto.open(alias, sealed) }
        } catch (e: UserNotAuthenticatedException) {
            biometricGate.authenticate(activity, "Unlock Vault to connect")
            withContext(Dispatchers.IO) { vaultCrypto.open(alias, sealed) }
        }
    }
}
