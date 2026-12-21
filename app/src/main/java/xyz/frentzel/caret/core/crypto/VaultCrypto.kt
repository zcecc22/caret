package xyz.frentzel.caret.core.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import xyz.frentzel.caret.core.crypto.VaultCrypto.Companion.ALIAS_BIOMETRIC_WINDOWED
import xyz.frentzel.caret.core.crypto.VaultCrypto.Companion.ALIAS_DEFAULT
import xyz.frentzel.caret.core.crypto.VaultCrypto.Companion.BIOMETRIC_WINDOW_SECONDS
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Which stored credentials this is - kept as a plain string column in CredentialEntity, see its KDoc. */
enum class CredentialType { PASSWORD, PRIVATE_KEY, KEYBOARD_INTERACTIVE, HARDWARE_KEY }

/** Ciphertext plus the GCM IV it was sealed with. Never reuse an IV - see `VaultCrypto.seal`. */
data class SealedBox(val iv: ByteArray, val ciphertext: ByteArray)

private const val ANDROID_KEYSTORE = "AndroidKeyStore"

/**
 * Name this on every [Cipher.getInstance] for a Keystore key. Unqualified, provider selection is
 * deferred to `init`, and `Cipher` keeps only the first exception any provider raised - which, with
 * BouncyCastle installed at position 1 for sshj, is BC's own NPE on a non-exportable key. The
 * [android.security.keystore.UserNotAuthenticatedException] behind it is what [CredentialVault]
 * needs to know a biometric prompt is due, and it never arrives.
 */
private const val ANDROID_KEYSTORE_CIPHER_PROVIDER = "AndroidKeyStoreBCWorkaround"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128

/**
 * AES-256-GCM under hardware-backed Android Keystore, across two aliases.
 *
 * ALIAS_DEFAULT needs no authentication beyond an unlocked device
 * ([KeyGenParameterSpec.Builder.setUnlockedDeviceRequired]).
 *
 * [ALIAS_BIOMETRIC_WINDOWED] is time-bound rather than per-use, because a per-use key costs one
 * prompt per secret per connect: an N-hop ProxyJump would mean N prompts, as would a private key
 * plus its passphrase. It sets
 * `setUserAuthenticationParameters(BIOMETRIC_WINDOW_SECONDS, AUTH_BIOMETRIC_STRONG)`: once
 * the user satisfies a `BIOMETRIC_STRONG` check, Gatekeeper lets any key on the device asking for
 * that authenticator run unprompted until the window lapses, so `Cipher.init` simply succeeds.
 * CredentialVault tries that plain path and only falls back to [BiometricGate] on
 * `UserNotAuthenticatedException`, which makes the first prompt of a connect cover the rest of it.
 *
 * Two consequences of a time-bound key are easy to get wrong. It cannot be driven by a
 * `CryptoObject` at all, and outside the window it is `Cipher.init` rather than `doFinal` that
 * throws - so there is no cipher to bind a prompt to, and the fallback has to prompt bare and then
 * retry the whole operation. The other is the trade-off
 * the user accepted when asking for this: during the window any secret under this alias unlocks,
 * not only the one they meant. Keystore scopes the keys to this app, and [BIOMETRIC_WINDOW_SECONDS]
 * bounds the rest. Labelling each prompt with its secret and merging key-plus-passphrase into one
 * blob were both considered; neither addresses the proxy-chain case that prompted the change.
 *
 * keystoreAlias records which alias sealed a row, fixed at creation: authentication parameters
 * cannot be altered on an existing Keystore key, so alias-aware code has to honour what a row
 * records.
 *
 * This class holds and uses keys; when biometric confirmation is required is decided by whoever
 * calls [newEncryptCipher]/[newDecryptCipher] with a biometric alias.
 */
@Singleton
class VaultCrypto @Inject constructor() {

    // Lazy so JVM tests can construct this without an AndroidKeyStore; only loading a key needs one.
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) } }

    /**
     * Generates the key for [alias] if it doesn't already exist in the Keystore. Idempotent. With
     * [requireBiometric] the key is usable for [BIOMETRIC_WINDOW_SECONDS] after a `BIOMETRIC_STRONG`
     * authentication; see this class's doc.
     */
    fun ensureKey(alias: String, requireBiometric: Boolean) {
        if (keyStore.containsAlias(alias)) return
        val builder =
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUnlockedDeviceRequired(true)
        if (requireBiometric) {
            builder
                .setUserAuthenticationRequired(true)
                .setUserAuthenticationParameters(
                    BIOMETRIC_WINDOW_SECONDS,
                    KeyProperties.AUTH_BIOMETRIC_STRONG
                )
        }
        val keyGenerator =
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        keyGenerator.init(builder.build())
        keyGenerator.generateKey()
    }

    /**
     * Replaces [alias] with a fresh key. Only for a key the Keystore has permanently invalidated (a
     * biometric key after a new fingerprint is enrolled): everything it sealed is unreadable already,
     * and without a new key nothing could ever be sealed under the alias again.
     */
    fun recreateKey(alias: String, requireBiometric: Boolean) {
        keyStore.deleteEntry(alias)
        ensureKey(alias, requireBiometric)
    }

    private fun secretKey(alias: String): SecretKey = keyStore.getKey(alias, null) as SecretKey

    /**
     * For [ALIAS_BIOMETRIC_WINDOWED] it is this call that throws
     * [android.security.keystore.UserNotAuthenticatedException] past the window, since a time-bound key
     * will not initialise before the user authenticates.
     */
    fun newEncryptCipher(alias: String): Cipher =
        Cipher.getInstance(TRANSFORMATION, ANDROID_KEYSTORE_CIPHER_PROVIDER)
            .apply { init(Cipher.ENCRYPT_MODE, secretKey(alias)) }

    /** A fresh `Cipher` in decrypt mode for the given [iv]. */
    fun newDecryptCipher(alias: String, iv: ByteArray): Cipher =
        Cipher.getInstance(TRANSFORMATION, ANDROID_KEYSTORE_CIPHER_PROVIDER).apply {
            init(Cipher.DECRYPT_MODE, secretKey(alias), GCMParameterSpec(GCM_TAG_BITS, iv))
        }

    /**
     * Encrypts [plaintext] under [alias] with a fresh cipher. The IV is whatever the Keystore generated
     * for this call - GCM must never reuse an IV under the same key, and [newEncryptCipher] generates a
     * new random one on every `init`.
     */
    fun seal(alias: String, plaintext: ByteArray): SealedBox {
        val c = newEncryptCipher(alias)
        val ciphertext = c.doFinal(plaintext)
        return SealedBox(iv = c.iv, ciphertext = ciphertext)
    }

    /** Inverse of [seal]. */
    fun open(alias: String, sealed: SealedBox): ByteArray {
        val c = newDecryptCipher(alias, sealed.iv)
        return c.doFinal(sealed.ciphertext)
    }

    companion object {
        const val ALIAS_DEFAULT = "vault_default"
        const val ALIAS_BIOMETRIC_WINDOWED = "vault_biometric_windowed"

        /** How long one authentication keeps [ALIAS_BIOMETRIC_WINDOWED] usable. This bounds the
         * trade-off described in the class doc, so it is not a free knob. */
        const val BIOMETRIC_WINDOW_SECONDS = 30
    }
}
