package xyz.frentzel.caret.ssh.sshj

import xyz.frentzel.caret.ssh.port.CryptoPolicy
import com.hierynomus.sshj.common.KeyDecryptionFailedException
import com.hierynomus.sshj.userauth.fido.SecurityKeyPrivateKey
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.userauth.password.PasswordUtils
import xyz.frentzel.caret.ssh.fido.SkKey
import xyz.frentzel.caret.ssh.port.DecodedKey
import xyz.frentzel.caret.ssh.port.KeyDecryptionFailed
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.port.UnsupportedKeyFormat

/**
 * Key files through sshj's readers. sshj reports a wrong passphrase as its own exception or, for
 * PuTTY, as "Invalid passphrase"; an unknown format as "No provider available". Both become Caret's
 * neutral exceptions here, with sshj's wording kept as the message.
 */
internal object SshjKeyFormats : KeyFormats {
    override fun decode(text: String, passphrase: String?): DecodedKey {
        val provider = try {
            SSHClient(sshjConfig(CryptoPolicy.MODERN)).loadKeys(text, null, passphrase?.let { PasswordUtils.createOneOff(it.toCharArray()) })
        } catch (e: java.io.IOException) {
            throw translate(e)
        }
        val private = try {
            provider.private
        } catch (e: java.io.IOException) {
            throw translate(e)
        } catch (e: KeyDecryptionFailedException) {
            throw translate(e)
        }
        return if (private is SecurityKeyPrivateKey) {
            DecodedKey.SecurityKey(SkKey(sshjPublicKey(private.publicKey), private.keyHandle, private.flags.toInt() and 0xFF))
        } else {
            DecodedKey.Software(private, sshjPublicKey(provider.public))
        }
    }

    private fun translate(e: Exception): Exception {
        val message = e.message ?: e.javaClass.simpleName
        return when {
            e is KeyDecryptionFailedException || message.contains("passphrase", ignoreCase = true) ||
                message.contains("password", ignoreCase = true) -> KeyDecryptionFailed(message, e)
            message.contains("No provider available", ignoreCase = true) -> UnsupportedKeyFormat(message, e)
            else -> e
        }
    }
}
