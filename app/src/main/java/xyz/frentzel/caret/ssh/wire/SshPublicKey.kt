package xyz.frentzel.caret.ssh.wire

import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.RSAPublicKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import xyz.frentzel.caret.core.crypto.CryptoProviders

const val SSH_RSA = "ssh-rsa"
const val SSH_ED25519 = "ssh-ed25519"
const val ECDSA_NISTP256 = "ecdsa-sha2-nistp256"
const val ECDSA_NISTP384 = "ecdsa-sha2-nistp384"
const val ECDSA_NISTP521 = "ecdsa-sha2-nistp521"
const val SK_SSH_ED25519 = "sk-ssh-ed25519@openssh.com"
const val SK_ECDSA_NISTP256 = "sk-ecdsa-sha2-nistp256@openssh.com"
private const val CERT_SUFFIX = "-cert-v01@openssh.com"

/** The type a certificate of [type] certifies: a security key's has its own `@openssh.com`, which the certificate's replaces. */
private fun certifiedType(type: String): String = type.removeSuffix(CERT_SUFFIX).let { if (it.startsWith("sk-")) "$it@openssh.com" else it }

private const val ED25519_LENGTH = 32

// SubjectPublicKeyInfo { AlgorithmIdentifier { 1.3.101.112 }, BIT STRING { key } }: 12 bytes, then the key.
private val ED25519_X509_PREFIX =
    byteArrayOf(0x30, 0x2A, 0x30, 0x05, 0x06, 0x03, 0x2B, 0x65, 0x70, 0x03, 0x21, 0x00)

/** The OpenSSH name of an ECDSA curve, its JCA name, and its field size in bytes. */
internal enum class SshCurve(val sshName: String, val jcaName: String, val fieldBytes: Int) {
    NISTP256("nistp256", "secp256r1", 32),
    NISTP384("nistp384", "secp384r1", 48),
    NISTP521("nistp521", "secp521r1", 66);

    val keyType: String get() = "ecdsa-sha2-$sshName"

    val parameters: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec(jcaName)) }
            .getParameterSpec(ECParameterSpec::class.java)
    }

    companion object {
        fun bySshName(name: String): SshCurve? = entries.firstOrNull { it.sshName == name }

        fun byFieldSize(bits: Int): SshCurve? = entries.firstOrNull { it.fieldBytes == (bits + 7) / 8 }
    }
}

/**
 * An SSH public key as OpenSSH writes it: the wire [blob] is the identity (what `authorized_keys`,
 * `known_hosts` and the agent carry), [type] its first field. Covers RSA, ECDSA on the three NIST
 * curves, Ed25519, the two `sk-*` security key types, and certificates of each. Parsing checks the
 * whole layout, so a blob that is accepted here is well formed.
 *
 * Library-free: nothing here knows which SSH library is in use.
 */
class SshPublicKey private constructor(blob: ByteArray, val type: String) {
    private val bytes = blob.copyOf()

    val blob: ByteArray get() = bytes.copyOf()

    val isCertificate: Boolean get() = type.endsWith(CERT_SUFFIX)

    /** For a certificate, the type of the key it certifies; otherwise [type]. */
    val keyType: String get() = if (isCertificate) certifiedType(type) else type

    val isSecurityKey: Boolean get() = keyType == SK_SSH_ED25519 || keyType == SK_ECDSA_NISTP256

    /** OpenSSH's `SHA256:` fingerprint, unpadded base64 of the blob's digest. */
    val sha256Fingerprint: String
        get() = "SHA256:" + Base64.getEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** The certificate itself, or null for a plain key. */
    val certificate: SshCertificate? get() = if (isCertificate) SshCertificate.parse(bytes) else null

    /** The key itself: for a certificate, the one it certifies. */
    val bareKey: SshPublicKey get() = certificate?.key ?: this

    /** `type base64 [comment]`, one line, as in `authorized_keys`. */
    fun line(comment: String? = null): String =
        "$type ${Base64.getEncoder().encodeToString(bytes)}" + if (comment.isNullOrEmpty()) "" else " $comment"

    /**
     * The JCA key, for verifying signatures. A security key gives its inner Ed25519 or P-256 key; a
     * certificate gives the key it certifies.
     */
    fun toJca(): PublicKey {
        val reader = SshWireReader(certificate?.key?.blob ?: bytes)
        return when (val t = reader.utf8()) {
            SSH_RSA -> {
                val e = reader.mpint()
                val n = reader.mpint()
                KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(n, e))
            }
            SSH_ED25519, SK_SSH_ED25519 -> ed25519Jca(reader.string())
            SK_ECDSA_NISTP256 -> ecJca(SshCurve.NISTP256, reader.also { it.string() }.string())
            else -> {
                val curve = SshCurve.entries.first { it.keyType == t }
                ecJca(curve, reader.also { it.string() }.string())
            }
        }
    }

    override fun equals(other: Any?): Boolean = other is SshPublicKey && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = bytes.contentHashCode()

    override fun toString(): String = "SshPublicKey($type $sha256Fingerprint)"

    companion object {
        /** Throws [SshWireException] if [blob] isn't a complete key of a supported type. */
        fun fromBlob(blob: ByteArray): SshPublicKey {
            val reader = SshWireReader(blob)
            val type = reader.utf8()
            if (type.endsWith(CERT_SUFFIX)) {
                SshCertificate.parse(blob)
            } else {
                readKeyFields(type, reader, null)
                reader.requireEnd()
            }
            return SshPublicKey(blob, type)
        }

        fun fromBlobOrNull(blob: ByteArray): SshPublicKey? = runCatching { fromBlob(blob) }.getOrNull()

        /**
         * `type base64 [comment]`, surrounding whitespace ignored. Null if it doesn't parse or if the
         * type token disagrees with the blob.
         */
        fun fromLine(line: String): SshPublicKey? {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 2) return null
            val blob = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull() ?: return null
            return fromBlobOrNull(blob)?.takeIf { it.type == parts[0] }
        }

        /** An RSA, EC (P-256/384/521) or Ed25519 JCA key, from any provider. */
        fun of(key: PublicKey): SshPublicKey {
            val writer = SshWireWriter()
            when {
                key is RSAPublicKey -> writer.string(SSH_RSA).mpint(key.publicExponent).mpint(key.modulus)
                key is ECPublicKey -> {
                    val curve = SshCurve.byFieldSize(key.params.curve.field.fieldSize)
                        ?: throw IllegalArgumentException("unsupported EC curve: ${key.params.curve.field.fieldSize} bits")
                    writer.string(curve.keyType).string(curve.sshName).string(ecPoint(curve, key.w))
                }
                key.algorithm in setOf("Ed25519", "EdDSA") -> writer.string(SSH_ED25519).string(ed25519Raw(key))
                else -> throw IllegalArgumentException("unsupported key: ${key.algorithm}")
            }
            return fromBlob(writer.bytes())
        }

        /**
         * Reads one key's fields after its type name, checking each; copies them to [copy] if given.
         * Shared by plain keys and certificates, whose body holds the same fields after a nonce.
         */
        internal fun readKeyFields(type: String, reader: SshWireReader, copy: SshWireWriter?) {
            when (type) {
                SSH_RSA -> {
                    val e = reader.mpint()
                    val n = reader.mpint()
                    if (e.signum() <= 0 || n.signum() <= 0) throw SshWireException("bad RSA key")
                    copy?.mpint(e)?.mpint(n)
                }
                SSH_ED25519 -> ed25519Field(reader).let { copy?.string(it) }
                SK_SSH_ED25519 -> {
                    val point = ed25519Field(reader)
                    val application = reader.string()
                    copy?.string(point)?.string(application)
                }
                SK_ECDSA_NISTP256 -> {
                    val (name, point) = ecFields(SshCurve.NISTP256, reader)
                    val application = reader.string()
                    copy?.string(name)?.string(point)?.string(application)
                }
                else -> {
                    val curve = SshCurve.entries.firstOrNull { it.keyType == type }
                        ?: throw SshWireException("unsupported key type: $type")
                    val (name, point) = ecFields(curve, reader)
                    copy?.string(name)?.string(point)
                }
            }
        }

        private fun ed25519Field(reader: SshWireReader): ByteArray =
            reader.string().also { if (it.size != ED25519_LENGTH) throw SshWireException("bad Ed25519 key") }

        private fun ecFields(curve: SshCurve, reader: SshWireReader): Pair<ByteArray, ByteArray> {
            val name = reader.string()
            if (name.toString(Charsets.US_ASCII) != curve.sshName) throw SshWireException("curve mismatch")
            val point = reader.string()
            if (point.size != 1 + 2 * curve.fieldBytes || point[0].toInt() != 4) throw SshWireException("bad EC point")
            return name to point
        }

        private fun ecPoint(curve: SshCurve, w: ECPoint): ByteArray =
            byteArrayOf(4) + unsigned(w.affineX, curve.fieldBytes) + unsigned(w.affineY, curve.fieldBytes)

        private fun unsigned(value: BigInteger, length: Int): ByteArray {
            val raw = value.toByteArray().let { if (it.size > length) it.copyOfRange(it.size - length, it.size) else it }
            return ByteArray(length - raw.size) + raw
        }

        private fun ecJca(curve: SshCurve, point: ByteArray): PublicKey {
            val n = curve.fieldBytes
            val w = ECPoint(BigInteger(1, point.copyOfRange(1, 1 + n)), BigInteger(1, point.copyOfRange(1 + n, 1 + 2 * n)))
            return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(w, curve.parameters))
        }

        /** The raw 32 bytes: the X.509 encoding is a fixed prefix and then the key, whoever made it. */
        private fun ed25519Raw(key: PublicKey): ByteArray {
            val encoded = key.encoded ?: throw IllegalArgumentException("Ed25519 key without an encoding")
            require(encoded.size == ED25519_X509_PREFIX.size + ED25519_LENGTH) { "unexpected Ed25519 encoding" }
            return encoded.copyOfRange(ED25519_X509_PREFIX.size, encoded.size)
        }

        private fun ed25519Jca(raw: ByteArray): PublicKey {
            CryptoProviders.install()
            return KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(ED25519_X509_PREFIX + raw))
        }
    }
}

/**
 * An OpenSSH certificate (PROTOCOL.certkeys): the certified [key], who it is for, when it is valid,
 * and the CA key that signed it. Parsing checks no signature. A host certificate is checked
 * against its CA by `KnownHostsEntry.trusts`, using [signedData] and [signature]; a user
 * certificate is the server's to check.
 */
class SshCertificate private constructor(
    val type: String,
    val key: SshPublicKey,
    val serial: Long,
    val certType: Int,
    val keyId: String,
    val principals: List<String>,
    val validAfter: Long,
    val validBefore: Long,
    /** Conditions a reader must refuse the certificate over if it doesn't know them; hosts have none defined. */
    val hasCriticalOptions: Boolean,
    val signatureKey: SshPublicKey,
    /** Everything the CA signed: the certificate up to, not including, its signature. */
    val signedData: ByteArray,
    /** The CA's signature, an SSH signature blob. */
    val signature: ByteArray,
) {
    val isUserCertificate: Boolean get() = certType == USER

    val isHostCertificate: Boolean get() = certType == HOST

    /** Whether [epochSeconds] is inside the validity window; both bounds are unsigned 64-bit. */
    fun isValidAt(epochSeconds: Long): Boolean =
        java.lang.Long.compareUnsigned(validAfter, epochSeconds) <= 0 &&
            java.lang.Long.compareUnsigned(epochSeconds, validBefore) < 0

    companion object {
        const val USER = 1
        const val HOST = 2

        fun parse(blob: ByteArray): SshCertificate {
            val reader = SshWireReader(blob)
            val type = reader.utf8()
            if (!type.endsWith(CERT_SUFFIX)) throw SshWireException("not a certificate: $type")
            val keyType = certifiedType(type)
            reader.string() // nonce
            val inner = SshWireWriter().string(keyType)
            SshPublicKey.readKeyFields(keyType, reader, inner)
            val serial = reader.uint64()
            val certType = reader.uint32().toInt()
            val keyId = reader.utf8()
            val principals = SshWireReader(reader.string()).let { p ->
                buildList { while (p.hasMore) add(p.utf8()) }
            }
            val validAfter = reader.uint64()
            val validBefore = reader.uint64()
            val criticalOptions = reader.string()
            reader.string() // extensions
            reader.string() // reserved
            val signatureKey = SshPublicKey.fromBlob(reader.string())
            val signedData = blob.copyOfRange(0, blob.size - reader.remaining)
            val signature = reader.string()
            reader.requireEnd()
            return SshCertificate(
                type, SshPublicKey.fromBlob(inner.bytes()), serial, certType, keyId, principals,
                validAfter, validBefore, criticalOptions.isNotEmpty(), signatureKey, signedData, signature,
            )
        }

        fun parseOrNull(blob: ByteArray): SshCertificate? = runCatching { parse(blob) }.getOrNull()
    }
}
