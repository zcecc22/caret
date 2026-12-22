package xyz.frentzel.caret.feature.keys

import xyz.frentzel.caret.ssh.port.KeyDecryptionFailed
import xyz.frentzel.caret.ssh.port.UnsupportedKeyFormat

/**
 * The backend's key reader says which failure it was ([KeyDecryptionFailed], [UnsupportedKeyFormat]);
 * its own wording stays in brackets so a case this misses is still diagnosable.
 */
internal fun keyImportErrorMessage(failure: Throwable): String {
    val raw = failure.message
    val advice = when {
        failure is KeyDecryptionFailed ->
            "Wrong passphrase, or this key needs one. Check it and try again."
        failure is UnsupportedKeyFormat ->
            "That isn't a private key file. Pick an OpenSSH, PEM or PuTTY .ppk key, not the .pub half."
        else -> null
    }
    return when {
        advice == null -> raw ?: "Could not store the key"
        raw == null -> advice
        else -> "$advice [$raw]"
    }
}
