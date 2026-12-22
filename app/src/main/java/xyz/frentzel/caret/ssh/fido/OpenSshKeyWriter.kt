package xyz.frentzel.caret.ssh.fido

import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import java.util.Base64

internal const val SK_ED25519 = "sk-ssh-ed25519@openssh.com"
internal const val SK_ECDSA = "sk-ecdsa-sha2-nistp256@openssh.com"
private const val NISTP256 = "nistp256"

private const val MAGIC = "openssh-key-v1\u0000"
private const val PEM_BEGIN = "-----BEGIN OPENSSH PRIVATE KEY-----"
private const val PEM_END = "-----END OPENSSH PRIVATE KEY-----"
private const val PEM_LINE = 70
private const val NONE_BLOCK_SIZE = 8

/**
 * The public half of an `sk-*` key: [point] is the raw Ed25519 key (32 bytes) or the uncompressed
 * P-256 point (65 bytes), [application] the FIDO relying party (`ssh:` unless `-O application=`).
 */
internal class SkPublicKey(val type: String, val point: ByteArray, val application: String) {
    init {
        require(type == SK_ED25519 || type == SK_ECDSA) { "not a security key type: $type" }
    }

    /** The SSH wire encoding: what goes in `authorized_keys`, base64. */
    fun blob(): ByteArray = SshWriter().apply { putKeyFields() }.bytes()

    fun publicKeyLine(comment: String): String =
        "$type ${Base64.getEncoder().encodeToString(blob())}" + if (comment.isEmpty()) "" else " $comment"

    fun SshWriter.putKeyFields() {
        string(type)
        if (type == SK_ECDSA) string(NISTP256)
        string(point)
        string(application)
    }
}

/**
 * Writes an unencrypted OpenSSH private key file for a security key, the same layout `ssh-keygen -K`
 * produces: the file holds no secret, only the key handle the authenticator needs to find the
 * credential, and the flags that say whether it wants a touch or the PIN. sshj reads these but has
 * no writer.
 */
internal fun writeSkPrivateKey(
    key: SkPublicKey,
    flags: Int,
    keyHandle: ByteArray,
    comment: String,
    random: SecureRandom = SecureRandom(),
): String {
    val check = random.nextInt()
    val private = SshWriter().apply {
        uint32(check)
        uint32(check)
        with(key) { putKeyFields() }
        byte(flags)
        string(keyHandle)
        string(ByteArray(0))
        string(comment)
        var pad = 1
        while (size % NONE_BLOCK_SIZE != 0) byte(pad++)
    }.bytes()
    val file = SshWriter().apply {
        raw(MAGIC.toByteArray(Charsets.US_ASCII))
        string("none")
        string("none")
        string(ByteArray(0))
        uint32(1)
        string(key.blob())
        string(private)
    }.bytes()
    val base64 = Base64.getEncoder().encodeToString(file).chunked(PEM_LINE)
    return (listOf(PEM_BEGIN) + base64 + PEM_END).joinToString("\n", postfix = "\n")
}

/** RFC 4251 encoding, enough for key files. */
internal class SshWriter {
    private val out = ByteArrayOutputStream()
    val size: Int get() = out.size()

    fun raw(bytes: ByteArray) = out.write(bytes)

    fun byte(value: Int) = out.write(value and 0xFF)

    fun uint32(value: Int) {
        for (shift in intArrayOf(24, 16, 8, 0)) out.write(value ushr shift and 0xFF)
    }

    fun string(bytes: ByteArray) {
        uint32(bytes.size)
        out.write(bytes)
    }

    fun string(text: String) = string(text.toByteArray(Charsets.UTF_8))

    fun bytes(): ByteArray = out.toByteArray()
}
