package xyz.frentzel.caret.ssh.sign

import java.math.BigInteger
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import xyz.frentzel.caret.ssh.wire.ECDSA_NISTP256
import xyz.frentzel.caret.ssh.wire.ECDSA_NISTP384
import xyz.frentzel.caret.ssh.wire.ECDSA_NISTP521
import xyz.frentzel.caret.ssh.wire.SK_ECDSA_NISTP256
import xyz.frentzel.caret.ssh.wire.SK_SSH_ED25519
import xyz.frentzel.caret.ssh.wire.SSH_ED25519
import xyz.frentzel.caret.ssh.wire.SSH_RSA
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireException
import xyz.frentzel.caret.ssh.wire.SshWireReader
import xyz.frentzel.caret.ssh.wire.SshWireWriter

const val RSA_SHA2_512 = "rsa-sha2-512"
const val RSA_SHA2_256 = "rsa-sha2-256"
private const val CERT_SUFFIX = "-cert-v01@openssh.com"

/**
 * Something that signs as one SSH key: [publicKey] is what a server or the agent is shown, and
 * [sign] returns a complete SSH signature blob (`string algorithm, string signature`, plus flags and
 * counter for a security key). Software keys, Keystore keys, security keys and certificates are all
 * signers, and the biometric confirmation wraps any of them; the SSH library only ever asks a
 * signer to sign, never sees a private key.
 */
interface SshSigner {
    val publicKey: SshPublicKey

    /** The signature algorithms this signer can produce, most preferred first. */
    val algorithms: List<String>

    fun sign(algorithm: String, data: ByteArray): ByteArray
}

/** The signature algorithms for a plain key type, in OpenSSH's preference order. */
fun signatureAlgorithmsFor(keyType: String): List<String> = when (keyType) {
    // ssh-rsa (SHA-1) last, for servers that predate rsa-sha2; the agent refuses it separately.
    SSH_RSA -> listOf(RSA_SHA2_512, RSA_SHA2_256, SSH_RSA)
    else -> listOf(keyType)
}

/**
 * The certificate form of a signature algorithm: `rsa-sha2-512` becomes
 * `rsa-sha2-512-cert-v01@openssh.com`, and `sk-ssh-ed25519@openssh.com` `sk-ssh-ed25519-cert-v01@openssh.com`.
 */
fun certificateAlgorithm(algorithm: String): String = "${algorithm.removeSuffix("@openssh.com")}$CERT_SUFFIX"

private fun jcaSignatureName(algorithm: String): String = when (algorithm) {
    RSA_SHA2_512 -> "SHA512withRSA"
    RSA_SHA2_256 -> "SHA256withRSA"
    SSH_RSA -> "SHA1withRSA"
    ECDSA_NISTP256, SK_ECDSA_NISTP256 -> "SHA256withECDSA"
    ECDSA_NISTP384 -> "SHA384withECDSA"
    ECDSA_NISTP521 -> "SHA512withECDSA"
    SSH_ED25519, SK_SSH_ED25519 -> "Ed25519"
    else -> throw IllegalArgumentException("unsupported signature algorithm: $algorithm")
}

private fun isEcdsa(algorithm: String) = algorithm.startsWith("ecdsa-sha2-") || algorithm == SK_ECDSA_NISTP256

/**
 * Signs with a JCA private key: a decoded key file or an Android Keystore key. The [Signature] is
 * created without naming a provider, so the provider is picked at `initSign` from those that accept
 * the key: AndroidKeyStore for a Keystore key (which has no `getS()` and no encoding), the platform
 * or Bouncy Castle (pinned for Ed25519) for the rest.
 */
class JcaSigner(
    private val privateKey: PrivateKey,
    override val publicKey: SshPublicKey,
    /** The Keystore signs with this key only what a fingerprint has just unlocked: [begin], the prompt, [finish]. */
    val unlockedPerSignature: Boolean = false,
) : SshSigner {
    init {
        require(!publicKey.isCertificate && !publicKey.isSecurityKey) { "not a plain key: ${publicKey.type}" }
    }

    override val algorithms: List<String> = signatureAlgorithmsFor(publicKey.type)

    override fun sign(algorithm: String, data: ByteArray): ByteArray {
        return finish(algorithm, begin(algorithm), data)
    }

    fun begin(algorithm: String): Signature {
        require(algorithm in algorithms) { "${publicKey.type} cannot sign $algorithm" }
        return Signature.getInstance(jcaSignatureName(algorithm)).apply { initSign(privateKey) }
    }

    fun finish(algorithm: String, begun: Signature, data: ByteArray): ByteArray {
        begun.update(data)
        val raw = begun.sign()
        val signature = if (isEcdsa(algorithm)) Der.toSshEcdsa(raw) else raw
        return SshWireWriter().string(algorithm).string(signature).bytes()
    }
}

/**
 * Offers [certificate] instead of the bare key and signs with [inner]: the request names the
 * certificate algorithm, the signature itself the key's own.
 */
class CertificateSigner(private val inner: SshSigner, certificate: SshPublicKey) : SshSigner {
    init {
        require(certificate.isCertificate) { "not a certificate: ${certificate.type}" }
    }

    override val publicKey: SshPublicKey = certificate

    override val algorithms: List<String> = inner.algorithms.map(::certificateAlgorithm)

    override fun sign(algorithm: String, data: ByteArray): ByteArray {
        require(algorithm in algorithms) { "${publicKey.type} cannot sign $algorithm" }
        return inner.sign(inner.algorithms.first { certificateAlgorithm(it) == algorithm }, data)
    }
}

/** Verifies an SSH signature blob made by [publicKey] (plain, security key, or certificate) over [data]. */
fun verifySshSignature(publicKey: SshPublicKey, data: ByteArray, signatureBlob: ByteArray): Boolean = runCatching {
    val key = publicKey.certificate?.key ?: publicKey
    val reader = SshWireReader(signatureBlob)
    val algorithm = reader.utf8()
    if (algorithm !in signatureAlgorithmsFor(key.type)) return false
    val signature = reader.string()
    val signed = if (key.isSecurityKey) {
        val flags = reader.byte()
        val counter = reader.uint32()
        val application = SshWireReader(key.blob).run {
            utf8()
            if (key.type == SK_ECDSA_NISTP256) string()
            string()
            utf8()
        }
        sha256(application.toByteArray(Charsets.UTF_8)) +
            SshWireWriter().byte(flags).uint32(counter).bytes() + sha256(data)
    } else {
        data
    }
    reader.requireEnd()
    Signature.getInstance(jcaSignatureName(algorithm)).run {
        initVerify(key.toJca())
        update(signed)
        verify(if (isEcdsa(algorithm)) Der.fromSshEcdsa(signature) else signature)
    }
}.getOrDefault(false)

internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

/** ECDSA signatures: JCA speaks DER `SEQUENCE { r, s }`, SSH two mpints. */
internal object Der {
    fun toSshEcdsa(der: ByteArray): ByteArray {
        val (r, s) = decode(der)
        return SshWireWriter().mpint(r).mpint(s).bytes()
    }

    fun fromSshEcdsa(ssh: ByteArray): ByteArray {
        val reader = SshWireReader(ssh)
        val r = reader.mpint()
        val s = reader.mpint()
        reader.requireEnd()
        return encode(r, s)
    }

    fun decode(der: ByteArray): Pair<BigInteger, BigInteger> {
        var position = 0
        fun byte(): Int = (der.getOrNull(position++) ?: throw SshWireException("truncated DER")).toInt() and 0xFF
        fun length(): Int {
            val first = byte()
            if (first < 0x80) return first
            var length = 0
            repeat(first and 0x7F) { length = length shl 8 or byte() }
            return length
        }
        fun integer(): BigInteger {
            if (byte() != 0x02) throw SshWireException("expected a DER INTEGER")
            val length = length()
            if (length <= 0 || position + length > der.size) throw SshWireException("bad DER INTEGER")
            return BigInteger(der.copyOfRange(position, position + length)).also { position += length }
        }
        if (byte() != 0x30) throw SshWireException("expected a DER SEQUENCE")
        length()
        return integer() to integer()
    }

    fun encode(r: BigInteger, s: BigInteger): ByteArray {
        fun lengthBytes(n: Int): ByteArray = when {
            n < 0x80 -> byteArrayOf(n.toByte())
            n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
            else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        }
        fun integer(value: BigInteger): ByteArray = value.toByteArray().let { byteArrayOf(0x02) + lengthBytes(it.size) + it }
        val body = integer(r) + integer(s)
        return byteArrayOf(0x30) + lengthBytes(body.size) + body
    }
}
