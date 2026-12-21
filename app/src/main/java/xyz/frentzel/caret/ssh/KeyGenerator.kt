package xyz.frentzel.caret.ssh

import net.schmizz.sshj.common.Buffer
import xyz.frentzel.caret.core.crypto.CryptoProviders
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** [label] is what both screens show; ECDSA is P-256 only, so the curve is left out of it. */
enum class GeneratedKeyAlgorithm(val label: String) { ED25519("ed25519"), RSA("RSA"), ECDSA_P256("ECDSA") }

data class GeneratedKey(val privateKeyPem: String, val publicKeyLine: String)

/**
 * RSA exports as a plain PKCS8 PEM, `getEncoded()` already being PKCS8 DER. ECDSA also goes out as
 * PKCS8, but its DER needs hand-assembly first - see [ecPkcs8WithoutInnerParams] for why.
 *
 * ed25519 cannot go out as PKCS8: `PKCS8KeyFile` throws on a PKCS8 ed25519 key, surfacing as
 * "exhausted available authentication methods" with no hint the key never parsed. Those go out in
 * OpenSSH's `openssh-key-v1` format, which sshj handles end to end.
 *
 * The PEM is unencrypted at the file level either way; VaultCrypto protects it at rest. An imported
 * key keeps whatever passphrase it arrived with.
 */
fun generateKeyPair(algorithm: GeneratedKeyAlgorithm, label: String? = null): GeneratedKey {
    CryptoProviders.install()
    val comment = publicKeyComment(label)
    val keyPairGenerator =
        when (algorithm) {
            GeneratedKeyAlgorithm.ED25519 -> KeyPairGenerator.getInstance("Ed25519")
            GeneratedKeyAlgorithm.RSA -> KeyPairGenerator.getInstance("RSA")
                .apply { initialize(RSA_KEY_SIZE_BITS) }
            GeneratedKeyAlgorithm.ECDSA_P256 -> KeyPairGenerator.getInstance("EC")
                .apply { initialize(ECGenParameterSpec("secp256r1")) }
        }
    val keyPair = keyPairGenerator.generateKeyPair()
    val pem =
        when (algorithm) {
            GeneratedKeyAlgorithm.ED25519 -> opensshV1PrivateKeyPem(keyPair, comment)
            GeneratedKeyAlgorithm.RSA -> pkcs8Pem(keyPair.private.encoded)
            GeneratedKeyAlgorithm.ECDSA_P256 -> pkcs8Pem(ecPkcs8WithoutInnerParams(keyPair))
        }
    return GeneratedKey(privateKeyPem = pem, publicKeyLine = opensshPublicKeyLine(keyPair.public, comment))
}

private const val RSA_KEY_SIZE_BITS = 3072
private const val OPENSSH_V1_CIPHER_BLOCK_SIZE = 8
private val OPENSSH_V1_AUTH_MAGIC = "openssh-key-v1".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)

private fun pkcs8Pem(encoded: ByteArray): String {
    val body = Base64.getEncoder().encodeToString(encoded).chunked(64).joinToString("\n")
    return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
}

/**
 * Neither the platform's PKCS8 encoding of an EC key nor BouncyCastle's `PrivateKeyInfoFactory`
 * produces what sshj's `PKCS8KeyFile` needs here: it reads the inner `ECPrivateKey` sequence's
 * public key unconditionally from index 2, which is only where it lands when the optional
 * `[0] parameters` field is *absent* (the curve is already in the outer `AlgorithmIdentifier`). The
 * JDK's encoding omits `[1] publicKey` entirely, and BC's always writes both `[0]` and `[1]`. So it is
 * built here, P-256 only:
 *
 * ```
 * PrivateKeyInfo ::= SEQUENCE { version 0,
 *   AlgorithmIdentifier { id-ecPublicKey, secp256r1 },
 *   OCTET STRING { ECPrivateKey ::= SEQUENCE { version 1, OCTET STRING d, [1] BIT STRING point } } }
 * ```
 */
private fun ecPkcs8WithoutInnerParams(keyPair: KeyPair): ByteArray {
    val publicKey = keyPair.public as ECPublicKey
    val privateKey = keyPair.private as ECPrivateKey
    val fieldSize = (publicKey.params.curve.field.fieldSize + 7) / 8
    val orderSize = (publicKey.params.order.bitLength() + 7) / 8
    val point =
        byteArrayOf(0x04) +
                fixedLengthBytes(publicKey.w.affineX, fieldSize) +
                fixedLengthBytes(publicKey.w.affineY, fieldSize)
    val innerKey =
        der(
            DER_SEQUENCE,
            der(DER_INTEGER, byteArrayOf(1)) +
                der(DER_OCTET_STRING, fixedLengthBytes(privateKey.s, orderSize)) +
                der(DER_CONTEXT_1, der(DER_BIT_STRING, byteArrayOf(0) + point)),
        )
    val algorithmId = der(DER_SEQUENCE, der(DER_OID, OID_EC_PUBLIC_KEY) + der(DER_OID, OID_SECP256R1))
    return der(DER_SEQUENCE, der(DER_INTEGER, byteArrayOf(0)) + algorithmId + der(DER_OCTET_STRING, innerKey))
}

private const val DER_INTEGER = 0x02
private const val DER_BIT_STRING = 0x03
private const val DER_OCTET_STRING = 0x04
private const val DER_OID = 0x06
private const val DER_SEQUENCE = 0x30
private const val DER_CONTEXT_1 = 0xA1

/** 1.2.840.10045.2.1 */
private val OID_EC_PUBLIC_KEY = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01)

/** 1.2.840.10045.3.1.7 */
private val OID_SECP256R1 = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07)

/** One DER element: [tag], definite length, [content]. */
private fun der(tag: Int, content: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    out.write(tag)
    val length = content.size
    when {
        length < 0x80 -> out.write(length)
        length <= 0xFF -> { out.write(0x81); out.write(length) }
        else -> { out.write(0x82); out.write(length shr 8); out.write(length and 0xFF) }
    }
    out.write(content)
    return out.toByteArray()
}

private fun fixedLengthBytes(value: BigInteger, length: Int): ByteArray {
    val raw = value.toByteArray()
    val trimmed = if (raw.size > length) raw.copyOfRange(raw.size - length, raw.size) else raw
    return ByteArray(length - trimmed.size) + trimmed
}

/**
 * The two pieces `openssh-key-v1` wants, neither exposed directly by the JCA key API. Ed25519's
 * encodings are fixed-layout: PKCS8 is a 16-byte prefix and the 32-byte seed (then, in the v2 form,
 * the public key), and X.509 is a 12-byte prefix and the 32-byte public key (RFC 8410).
 */
private fun ed25519RawKeyMaterial(keyPair: KeyPair): Pair<ByteArray, ByteArray> {
    val pkcs8 = keyPair.private.encoded
    val x509 = keyPair.public.encoded
    require(pkcs8.size >= ED25519_PKCS8_SEED_OFFSET + ED25519_KEY_LENGTH &&
            pkcs8.copyOfRange(ED25519_PKCS8_OID_OFFSET, ED25519_PKCS8_SEED_OFFSET).contentEquals(ED25519_PKCS8_OID_TO_SEED)) {
        "Unexpected Ed25519 private key encoding"
    }
    require(x509.size == ED25519_X509_PREFIX.size + ED25519_KEY_LENGTH &&
            x509.copyOfRange(0, ED25519_X509_PREFIX.size).contentEquals(ED25519_X509_PREFIX)) {
        "Unexpected Ed25519 public key encoding"
    }
    val seed = pkcs8.copyOfRange(ED25519_PKCS8_SEED_OFFSET, ED25519_PKCS8_SEED_OFFSET + ED25519_KEY_LENGTH)
    return seed to x509.copyOfRange(ED25519_X509_PREFIX.size, x509.size)
}

private const val ED25519_KEY_LENGTH = 32

// SEQUENCE { INTEGER version, SEQUENCE { OID 1.3.101.112 }, OCTET STRING { OCTET STRING seed } ...
// The first 5 bytes (sequence length, version 0 or 1) vary; from the algorithm id on they don't.
private const val ED25519_PKCS8_OID_OFFSET = 5
private const val ED25519_PKCS8_SEED_OFFSET = 16
private val ED25519_PKCS8_OID_TO_SEED =
    byteArrayOf(0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20)
private val ED25519_X509_PREFIX =
    byteArrayOf(0x30, 0x2A, 0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70, 0x03, 0x21, 0x00)

private fun opensshV1PrivateKeyPem(keyPair: KeyPair, comment: String): String {
    val (seed, rawPublic) = ed25519RawKeyMaterial(keyPair)
    val publicKeyBlob = Buffer.PlainBuffer().putPublicKey(keyPair.public).compactData

    val checkint = SecureRandom().nextInt()
    val privateSection =
        Buffer.PlainBuffer()
            .putUInt32FromInt(checkint)
            .putUInt32FromInt(checkint)
            .putString("ssh-ed25519")
            .putString(rawPublic)
            .putString(seed + rawPublic)
            .putString(comment)
    val unpaddedLength = privateSection.compactData.size
    val paddingLength =
        (OPENSSH_V1_CIPHER_BLOCK_SIZE - unpaddedLength % OPENSSH_V1_CIPHER_BLOCK_SIZE) % OPENSSH_V1_CIPHER_BLOCK_SIZE
    for (padByte in 1..paddingLength) privateSection.putByte(padByte.toByte())

    val outer =
        Buffer.PlainBuffer()
            .putRawBytes(OPENSSH_V1_AUTH_MAGIC)
            .putString("none")
            .putString("none")
            .putString(ByteArray(0))
            .putUInt32FromInt(1)
            .putString(publicKeyBlob)
            .putString(privateSection.compactData)

    val body = Base64.getEncoder().encodeToString(outer.compactData).chunked(70).joinToString("\n")
    return "-----BEGIN OPENSSH PRIVATE KEY-----\n$body\n-----END OPENSSH PRIVATE KEY-----\n"
}
