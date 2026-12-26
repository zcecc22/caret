package xyz.frentzel.caret.ssh.port

import java.io.IOException

/**
 * The algorithms a client offers, by SSH name, in preference order. Every backend offers exactly
 * these lists (LiveServerCryptoTest), so the policy is Caret's, not the library's.
 *
 * - [MODERN], the default: post-quantum hybrids first (ML-KEM for OpenSSH 9.9+, sntrup761 for
 *   OpenSSH 9.0–9.8), then X25519 and the large DH groups; AEAD ciphers first, CTR only with an
 *   encrypt-then-MAC. Nothing that ssh-audit flags.
 * - [LEGACY], a server's "Allow Legacy Algorithms": adds the NIST curves, DH group exchange,
 *   group14, CBC and the MACs that are not encrypt-then-MAC, for old servers and network gear.
 *   The hybrids stay first, so a modern server still negotiates them.
 *
 * Host key and user key algorithms are the same for both: Ed25519, ECDSA, RSA with SHA-2, their
 * certificates and the security key types; never `ssh-rsa` (SHA-1).
 */
enum class CryptoPolicy(
    val keyExchange: List<String>,
    val ciphers: List<String>,
    val macs: List<String>,
) {
    MODERN(
        keyExchange = POST_QUANTUM_KEX + MODERN_CLASSICAL_KEX,
        ciphers = MODERN_CIPHERS,
        macs = MODERN_MACS,
    ),
    LEGACY(
        keyExchange = POST_QUANTUM_KEX + MODERN_CLASSICAL_KEX + LEGACY_KEX,
        ciphers = MODERN_CIPHERS + LEGACY_CIPHERS,
        macs = MODERN_MACS + LEGACY_MACS,
    );

    companion object {
        private val legacyOnly = (LEGACY.keyExchange + LEGACY.ciphers + LEGACY.macs).toSet() -
            (MODERN.keyExchange + MODERN.ciphers + MODERN.macs).toSet()

        /** Whether allowing legacy algorithms adds one of [offered], what a server listed where nothing matched. */
        fun legacyHelps(policy: CryptoPolicy, offered: Collection<String>): Boolean =
            policy != LEGACY && offered.any { it in legacyOnly }

        fun of(allowLegacy: Boolean): CryptoPolicy = if (allowLegacy) LEGACY else MODERN
    }
}

private val POST_QUANTUM_KEX = listOf(
    "mlkem768x25519-sha256",
    "sntrup761x25519-sha512",
    "sntrup761x25519-sha512@openssh.com",
)

private val MODERN_CLASSICAL_KEX = listOf(
    "curve25519-sha256",
    "curve25519-sha256@libssh.org",
    "diffie-hellman-group16-sha512",
    "diffie-hellman-group18-sha512",
)

private val LEGACY_KEX = listOf(
    "ecdh-sha2-nistp256",
    "ecdh-sha2-nistp384",
    "ecdh-sha2-nistp521",
    "diffie-hellman-group-exchange-sha256",
    "diffie-hellman-group14-sha256",
    "diffie-hellman-group14-sha1",
)

private val MODERN_CIPHERS = listOf(
    "chacha20-poly1305@openssh.com",
    "aes256-gcm@openssh.com",
    "aes128-gcm@openssh.com",
    "aes256-ctr",
    "aes192-ctr",
    "aes128-ctr",
)

private val LEGACY_CIPHERS = listOf("aes256-cbc", "aes192-cbc", "aes128-cbc")

private val MODERN_MACS = listOf("hmac-sha2-512-etm@openssh.com", "hmac-sha2-256-etm@openssh.com")

private val LEGACY_MACS = listOf("hmac-sha2-512", "hmac-sha2-256", "hmac-sha1")

/**
 * What a connection negotiated, client to server: the key exchange, the host key algorithm, the
 * cipher, and the MAC (null for an AEAD cipher, which authenticates itself).
 */
data class Negotiated(val kex: String, val hostKey: String, val cipher: String, val mac: String?) {
    /** A hybrid key exchange: recorded traffic stays secret even from a future quantum computer. */
    val postQuantum: Boolean get() = kex.startsWith("mlkem") || kex.startsWith("sntrup")

    companion object {
        fun of(kex: String, hostKey: String, cipher: String, mac: String?): Negotiated =
            Negotiated(kex, hostKey, cipher, mac?.takeUnless { cipher.isAead() || it.isBlank() || it == "none" })

        private fun String.isAead() = startsWith("chacha20-poly1305") || contains("-gcm")
    }
}

/**
 * Key exchange found nothing both sides accept. [legacyHelps]: the server offered something that
 * [CryptoPolicy.LEGACY] accepts and the policy in use doesn't.
 */
class SshNegotiationFailed(message: String, cause: Throwable?, val legacyHelps: Boolean) : IOException(message, cause)
