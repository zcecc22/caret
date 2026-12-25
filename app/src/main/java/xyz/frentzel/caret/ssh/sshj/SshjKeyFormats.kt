package xyz.frentzel.caret.ssh.sshj

import com.hierynomus.sshj.common.KeyDecryptionFailedException
import com.hierynomus.sshj.userauth.fido.SecurityKeyPrivateKey
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.userauth.password.PasswordUtils
import xyz.frentzel.caret.ssh.fido.SkKey
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.DecodedKey
import xyz.frentzel.caret.ssh.port.KeyDecryptionFailed
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.port.UnsupportedKeyFormat
import xyz.frentzel.caret.ssh.port.keyFileText

/**
 * Key files through sshj's readers. sshj reports a wrong passphrase as its own exception or, for
 * PuTTY, as "Invalid passphrase"; an unknown format as "No provider available". Both become Caret's
 * neutral exceptions here, with sshj's wording kept as the message. Anything else is a file it can't read.
 */
internal object SshjKeyFormats : KeyFormats {
    override fun decode(text: String, passphrase: String?): DecodedKey =
        try {
            read(keyFileText(text), passphrase)
        } catch (e: Exception) {
            // sshj and Bouncy Castle also throw unchecked exceptions at a damaged file.
            throw translate(e, passphraseSuspect = passphrase != null && ENCRYPTED_PEM.containsMatchIn(text))
        }

    private fun read(text: String, passphrase: String?): DecodedKey {
        val provider = SSHClient(sshjConfig(CryptoPolicy.MODERN)).loadKeys(text, null, passphrase?.let { PasswordUtils.createOneOff(it.toCharArray()) })
        val private = provider.private
        return if (private is SecurityKeyPrivateKey) {
            DecodedKey.SecurityKey(SkKey(sshjPublicKey(private.publicKey), private.keyHandle, private.flags.toInt() and 0xFF))
        } else {
            DecodedKey.Software(private, sshjPublicKey(provider.public))
        }
    }

    /** The PEM formats without a checksum: a wrong passphrase can decrypt to garbage, and then only reading that fails. */
    private val ENCRYPTED_PEM = Regex("Proc-Type:\\s*4,\\s*ENCRYPTED|BEGIN ENCRYPTED PRIVATE KEY")

    private fun translate(e: Exception, passphraseSuspect: Boolean): Exception {
        val message = e.message ?: e.javaClass.simpleName
        return when {
            e is KeyDecryptionFailedException || message.contains("passphrase", ignoreCase = true) ||
                message.contains("password", ignoreCase = true) -> KeyDecryptionFailed(message, e)
            message.contains("No provider available", ignoreCase = true) -> UnsupportedKeyFormat(message, e)
            passphraseSuspect -> KeyDecryptionFailed("Wrong Passphrase, or the File is damaged.", e)
            // Never sshj's own wording: it quotes the line it failed on, which can be the Private Key.
            else -> UnsupportedKeyFormat("The File is damaged, incomplete, or of a Key Type Caret can't read.", e)
        }
    }
}
