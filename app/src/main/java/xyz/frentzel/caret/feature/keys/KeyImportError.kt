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
            "Wrong Passphrase, or this Key needs one. Check it and try again."
        failure is UnsupportedKeyFormat ->
            "That isn't a Private Key File. Pick an OpenSSH, PEM or PuTTY .ppk Key, not the .pub half."
        else -> null
    }
    return when {
        advice == null -> raw ?: "Could not store the Key"
        raw == null -> advice
        else -> "$advice [$raw]"
    }
}
