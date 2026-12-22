package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.KeyFormats
import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import java.security.PublicKey

/** A key or certificate file is a few KB at most; anything past this is refused rather than read into memory whole. */
private const val MAX_KEY_FILE_BYTES = 1 * 1024 * 1024

suspend fun readKeyText(resolver: ContentResolver, uri: Uri): String =
    withContext(Dispatchers.IO) {
        val stream = resolver.openInputStream(uri) ?: throw IOException("Could not open $uri")
        stream.use {
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (true) {
                val read = it.read(chunk)
                if (read == -1) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > MAX_KEY_FILE_BYTES) {
                    throw IOException("That file is larger than 1 MB - not a key or certificate")
                }
            }
            buffer.toString(Charsets.UTF_8.name())
        }
    }

/**
 * Returns the OpenSSH public-key line for the "confirm what you imported" step.
 *
 * The only choke point on the import path. `AddEditHostScreen.save` refuses to store a key it has
 * no parsed public line for, so a rejection here is a rejection everywhere.
 */
fun KeyFormats.publicKeyLineOf(privateKeyPem: String, passphrase: String?, label: String? = null): String =
    decode(privateKeyPem, passphrase).publicKey.line(publicKeyComment(label))

/**
 * True if [certificateLine] decodes to an OpenSSH certificate, with no private key to cross-check
 * against - the fallback when the stored key can't be decrypted right now (see AddEditHostScreen's
 * certificate picker for the biometric-unavailable case that needs this).
 */
fun parsesAsCertificate(certificateLine: String): Boolean =
    SshPublicKey.fromLine(certificateLine)?.isCertificate == true

/**
 * True if [certificateLine] is an OpenSSH certificate for the key in [publicKeyLine]: the
 * certificate carries the key it certifies, so the match needs neither the private key nor sshj.
 */
fun certificateMatchesKey(certificateLine: String, publicKeyLine: String): Boolean {
    val certified = SshPublicKey.fromLine(certificateLine)?.certificate?.key ?: return false
    return certified == SshPublicKey.fromLine(publicKeyLine)
}

/** The JCA key in a plain key line (RSA, ECDSA, Ed25519), for verifying signatures; null otherwise. */
fun parsePublicKeyLine(line: String): PublicKey? =
    SshPublicKey.fromLine(line)?.takeUnless { it.isCertificate || it.isSecurityKey }?.toJca()

/**
 * A public key line ends at the first newline, so a label with one in it would split the line and
 * leave the rest looking like a second key.
 */
fun publicKeyComment(label: String?): String =
    label.orEmpty().replace(Regex("[\\p{Cc}\\p{Zl}\\p{Zp}]+"), " ").trim().ifEmpty { DEFAULT_PUBLIC_KEY_COMMENT }

const val DEFAULT_PUBLIC_KEY_COMMENT = "caret"

fun opensshPublicKeyLine(publicKey: PublicKey, comment: String = DEFAULT_PUBLIC_KEY_COMMENT): String =
    SshPublicKey.of(publicKey).line(comment)
