package xyz.frentzel.caret.ssh

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import android.util.Log
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.PublicKey
import java.security.UnrecoverableKeyException
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.UUID
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey

private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val HARDWARE_ALIAS_PREFIX = "ssh_hw_"

/** Without it the phone makes no certificates. It says nothing: nobody is waiting to check a fresh one. */
private const val ATTESTATION_CHALLENGE = "Caret SSH Key"

internal enum class HardwareKeyLevel(val label: String) {
    STRONGBOX("StrongBox"),
    SECURE_HARDWARE("Secure Hardware"),
    SOFTWARE("Software"),
}

internal sealed interface HardwareKeyResult {
    data class Created(val alias: String, val publicKeyLine: String, val level: HardwareKeyLevel) : HardwareKeyResult
    data object NotInHardware : HardwareKeyResult
}

private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

/** What the Keystore says about a Key's entry. */
internal data class HardwareKeyState(
    val level: HardwareKeyLevel,
    /** The security chip refuses to sign without a fingerprint each time. */
    val needsFingerprint: Boolean = false,
    /** The phone certified how the Key was made ([hardwareKeyProof]). */
    val hasProof: Boolean = false,
)

private fun generate(alias: String, strongBox: Boolean, needsFingerprint: Boolean, attested: Boolean): PublicKey {
    val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
    generator.initialize(
        KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setIsStrongBoxBacked(strongBox)
            .apply {
                if (attested) setAttestationChallenge(ATTESTATION_CHALLENGE.toByteArray())
                if (needsFingerprint) {
                    setUserAuthenticationRequired(true)
                    // 0 seconds: every use. Adding a fingerprint to the phone ends the Key.
                    setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                    setInvalidatedByBiometricEnrollment(true)
                }
            }
            .build(),
    )
    return generator.generateKeyPair().public
}

/** StrongBox if the phone has it. Without the proof if the phone can't certify Keys, or can't now (some need a network). */
private fun generateBest(alias: String, needsFingerprint: Boolean): PublicKey {
    fun atLevel(attested: Boolean): PublicKey = try {
        generate(alias, strongBox = true, needsFingerprint, attested)
    } catch (_: StrongBoxUnavailableException) {
        generate(alias, strongBox = false, needsFingerprint, attested)
    }
    return try {
        atLevel(attested = true)
    } catch (e: ProviderException) {
        Log.i("HardwareKey", "no attestation: ${e.message}")
        atLevel(attested = false)
    }
}

internal fun generateHardwareKey(label: String?, needsFingerprint: Boolean = false): HardwareKeyResult {
    val alias = "$HARDWARE_ALIAS_PREFIX${UUID.randomUUID()}"
    val publicKey = generateBest(alias, needsFingerprint)
    try {
        val state = hardwareKeyState(alias)
        if (state == null || state.level == HardwareKeyLevel.SOFTWARE) {
            deleteHardwareKey(alias)
            return HardwareKeyResult.NotInHardware
        }
        check(state.needsFingerprint == needsFingerprint) { "The Keystore ignored the fingerprint requirement." }
        return HardwareKeyResult.Created(alias, opensshPublicKeyLine(publicKey, publicKeyComment(label)), state.level)
    } catch (e: Exception) {
        runCatching { deleteHardwareKey(alias) }
        throw e
    }
}

internal fun deleteHardwareKey(alias: String) {
    keyStore().deleteEntry(alias)
}

/**
 * Only aliases created before this process started are candidates: a key generated now exists in
 * Keystore a moment before its row is inserted, and must not be swept in that gap.
 */
internal fun orphanedHardwareAliases(
    createdAtByAlias: Map<String, Long?>,
    referencedAliases: Set<String>,
    processStartMillis: Long,
): List<String> = createdAtByAlias.filter { (alias, createdAt) ->
    alias.startsWith(HARDWARE_ALIAS_PREFIX) && alias !in referencedAliases &&
        createdAt != null && createdAt < processStartMillis
}.keys.toList()

internal fun sweepOrphanedHardwareKeys(referencedAliases: Set<String>, processStartMillis: Long) {
    val store = keyStore()
    val createdAtByAlias = store.aliases().toList().associateWith { store.getCreationDate(it)?.time }
    orphanedHardwareAliases(createdAtByAlias, referencedAliases, processStartMillis).forEach {
        runCatching { store.deleteEntry(it) }
    }
}

internal fun hardwareKeyState(alias: String): HardwareKeyState? {
    val store = keyStore()
    val key = store.getKey(alias, null) as? PrivateKey ?: return null
    val info = KeyFactory.getInstance(key.algorithm, ANDROID_KEYSTORE).getKeySpec(key, KeyInfo::class.java)
    val level = when (info.securityLevel) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> HardwareKeyLevel.STRONGBOX
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT, KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE ->
            HardwareKeyLevel.SECURE_HARDWARE
        else -> HardwareKeyLevel.SOFTWARE
    }
    return HardwareKeyState(
        level,
        needsFingerprint = info.isUserAuthenticationRequired,
        // Alone, it is the Keystore's own placeholder, signed by nobody.
        hasProof = (store.getCertificateChain(alias)?.size ?: 0) > 1,
    )
}

/** The Public Key's line, then the phone's certificates for it, for `tools/verify-key-proof`. Null without them. */
internal fun hardwareKeyProof(alias: String, publicKeyLine: String): String? {
    val chain = keyStore().getCertificateChain(alias)?.takeIf { it.size > 1 } ?: return null
    return proofText(publicKeyLine, chain.map { it.encoded })
}

internal fun proofText(publicKeyLine: String, certificates: List<ByteArray>): String =
    publicKeyLine.trim() + "\n" + certificates.joinToString("") {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(it)
        "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
    }

internal fun signerFor(authMethod: AuthMethod.HardwareKey): SshSigner {
    val stored = try {
        keyStore().getEntry(authMethod.alias, null)
    } catch (e: UnrecoverableKeyException) {
        if (e.cause is KeyPermanentlyInvalidatedException) throw HardwareKeyLost()
        throw e
    }
    val entry = stored as? KeyStore.PrivateKeyEntry
        ?: error("The Hardware Key \"${authMethod.label}\" is missing from this phone's Keystore. Delete it and generate a new one.")
    val needsFingerprint = hardwareKeyState(authMethod.alias)?.needsFingerprint == true
    return JcaSigner(entry.privateKey, SshPublicKey.of(entry.certificate.publicKey), needsFingerprint)
}
