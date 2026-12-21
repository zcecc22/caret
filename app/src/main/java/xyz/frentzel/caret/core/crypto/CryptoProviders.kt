package xyz.frentzel.caret.core.crypto

import net.schmizz.sshj.common.SecurityUtils
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Provider
import java.security.Security

/**
 * The JCA provider order: the platform first, BouncyCastle as the fallback.
 *
 * - Android's own stripped-down "BC" is removed and the full BouncyCastle added **last**, so AES,
 *   GCM, SHA-2, HMAC, RSA, EC, ECDH, DH and SecureRandom come from the platform (Conscrypt), and
 *   BouncyCastle serves only what the platform lacks: sshj's `CHACHA`/`POLY1305` for
 *   chacha20-poly1305@openssh.com, and anything else no platform provider claims.
 * - Ed25519 and X25519 are pinned to BouncyCastle by [PinnedBouncyCastle] at position 1. Newer
 *   Android versions serve them from Conscrypt too, but sshj only encodes an Ed25519 key whose
 *   algorithm name is "EdDSA" or "Ed25519", which Conscrypt's keys are not, and a key exchange must
 *   not mix one provider's keys with another's agreement.
 * - sshj is told to look providers up in that order instead of naming "BC" for everything.
 *
 * BouncyCastle stays a library either way: sshj calls it directly for encrypted PEM keys
 * (bcpkix), PuTTY v3's Argon2 and ML-KEM.
 *
 * Idempotent. Called from `CaretApplication.onCreate` and before any key is generated or any sshj
 * config is built, so the JVM tests get the same order.
 */
object CryptoProviders {
    /** The algorithms [PinnedBouncyCastle] takes from BouncyCastle, by engine type. */
    internal val PINNED: Map<String, List<String>> =
        mapOf(
            "KeyFactory" to listOf("Ed25519", "EdDSA", "X25519", "XDH"),
            "KeyPairGenerator" to listOf("Ed25519", "EdDSA", "X25519", "XDH"),
            "Signature" to listOf("Ed25519", "EdDSA"),
            "KeyAgreement" to listOf("X25519", "XDH"),
        )

    internal const val PINNED_NAME = "CaretPinnedBC"

    @Synchronized
    fun install() {
        if (Security.getProvider(PINNED_NAME) != null) return
        val bouncyCastle =
            Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) as? BouncyCastleProvider
                ?: run {
                    // Android's own "BC" is a stripped-down build under the same name.
                    Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
                    BouncyCastleProvider().also { Security.addProvider(it) }
                }
        // Last, even if something registered it earlier: everything else goes to the platform.
        Security.removeProvider(bouncyCastle.name)
        Security.addProvider(bouncyCastle)
        Security.insertProviderAt(PinnedBouncyCastle(bouncyCastle), 1)

        // Order matters: setSecurityProvider(null) resets the register flag.
        SecurityUtils.setSecurityProvider(null)
        SecurityUtils.setRegisterBouncyCastle(false)
    }

    /** Re-publishes a few of BouncyCastle's services under its own name, ahead of the platform. */
    private class PinnedBouncyCastle(bouncyCastle: Provider) :
        Provider(PINNED_NAME, 1.0, "Ed25519 and X25519 from BouncyCastle") {
        init {
            for ((type, algorithms) in PINNED) {
                for (algorithm in algorithms) {
                    val service = bouncyCastle.getService(type, algorithm) ?: continue
                    putService(Service(this, type, algorithm, service.className, null, null))
                }
            }
        }
    }
}
