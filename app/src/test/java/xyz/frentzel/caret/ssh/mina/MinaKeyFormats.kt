package xyz.frentzel.caret.ssh.mina

import java.util.Base64
import org.apache.sshd.common.NamedResource
import org.apache.sshd.common.config.keys.FilePasswordProvider
import org.apache.sshd.common.util.security.SecurityUtils
import org.apache.sshd.putty.PuttyKeyUtils
import xyz.frentzel.caret.ssh.fido.SkKey
import xyz.frentzel.caret.ssh.port.DecodedKey
import xyz.frentzel.caret.ssh.port.KeyDecryptionFailed
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.port.UnsupportedKeyFormat
import xyz.frentzel.caret.ssh.port.keyFileText
import xyz.frentzel.caret.ssh.wire.SK_ECDSA_NISTP256
import xyz.frentzel.caret.ssh.wire.SK_SSH_ED25519
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader

private const val PUTTY_HEADER = "PuTTY-User-Key-File-"
private const val OPENSSH_BEGIN = "-----BEGIN OPENSSH PRIVATE KEY-----"
private const val OPENSSH_END = "-----END OPENSSH PRIVATE KEY-----"
private val OPENSSH_MAGIC = "openssh-key-v1\u0000".toByteArray()

/**
 * Key files through MINA's readers (OpenSSH, PEM, PKCS#8, and PuTTY through sshd-putty). MINA has
 * no reader for security key files, so an unencrypted `sk-*` OpenSSH file, the only kind
 * ssh-keygen writes for them, is read here. Any failure on an encrypted file counts as a wrong or
 * missing passphrase, with MINA's own message kept.
 */
internal object MinaKeyFormats : KeyFormats {
    override fun decode(text: String, passphrase: String?): DecodedKey = read(keyFileText(text), passphrase)

    private fun read(text: String, passphrase: String?): DecodedKey {
        securityKey(text)?.let { return DecodedKey.SecurityKey(it) }
        val trimmed = text.trim()
        if (!trimmed.startsWith(PUTTY_HEADER) && !trimmed.startsWith("-----BEGIN ")) {
            throw UnsupportedKeyFormat("Not a private key file MINA reads", null)
        }
        val password = passphrase?.let { FilePasswordProvider.of(it) } ?: FilePasswordProvider.EMPTY
        val pair = try {
            val loaded = if (trimmed.startsWith(PUTTY_HEADER)) {
                PuttyKeyUtils.DEFAULT_INSTANCE.loadKeyPairs(null, NamedResource.ofName("key"), password, trimmed)
            } else {
                SecurityUtils.loadKeyPairIdentities(null, NamedResource.ofName("key"), trimmed.byteInputStream(), password)
            }
            loaded?.firstOrNull() ?: throw UnsupportedKeyFormat("MINA found no key in that file", null)
        } catch (e: UnsupportedKeyFormat) {
            throw e
        } catch (e: Exception) {
            if (isEncrypted(trimmed)) throw KeyDecryptionFailed(e.message ?: e.javaClass.simpleName, e)
            throw UnsupportedKeyFormat(e.javaClass.simpleName, e)
        }
        return DecodedKey.Software(pair.private, SshPublicKey.fromBlob(pair.public.sshBlob()))
    }

    private fun isEncrypted(text: String): Boolean = when {
        text.startsWith(PUTTY_HEADER) -> !text.contains("Encryption: none")
        text.startsWith(OPENSSH_BEGIN) -> openSshBody(text)?.let { SshWireReader(it, OPENSSH_MAGIC.size).utf8() != "none" } ?: false
        else -> text.contains("ENCRYPTED")
    }

    private fun openSshBody(text: String): ByteArray? {
        val body = text.trim().removePrefix(OPENSSH_BEGIN).removeSuffix(OPENSSH_END).filterNot { it.isWhitespace() }
        val bytes = runCatching { Base64.getDecoder().decode(body) }.getOrNull() ?: return null
        return bytes.takeIf { it.size > OPENSSH_MAGIC.size && it.copyOf(OPENSSH_MAGIC.size).contentEquals(OPENSSH_MAGIC) }
    }

    /** An unencrypted openssh-key-v1 file holding one `sk-*` key, as PROTOCOL.u2f lays it out. */
    private fun securityKey(text: String): SkKey? {
        if (!text.trim().startsWith(OPENSSH_BEGIN)) return null
        val reader = SshWireReader(openSshBody(text) ?: return null, OPENSSH_MAGIC.size)
        if (reader.utf8() != "none" || reader.utf8() != "none") return null
        reader.string() // kdf options
        if (reader.uint32() != 1L) return null
        val publicKey = SshPublicKey.fromBlobOrNull(reader.string())?.takeIf { it.isSecurityKey } ?: return null
        val private = SshWireReader(reader.string())
        if (private.uint32() != private.uint32()) return null
        when (private.utf8()) {
            SK_SSH_ED25519 -> private.string()
            SK_ECDSA_NISTP256 -> { private.string(); private.string() }
            else -> return null
        }
        private.string() // application, also in the public key
        val flags = private.byte().toInt() and 0xFF
        return SkKey(publicKey, private.string(), flags)
    }
}
