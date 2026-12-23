package xyz.frentzel.caret.core.crypto

import android.security.keystore.KeyPermanentlyInvalidatedException

/**
 * The app's own refusals ([IllegalStateException]) and the system's biometric prompt errors are
 * already written for a person. Anything else is a keystore or crypto message that doesn't say what
 * to do, and re-entering the secret reseals it.
 */
fun unlockFailureMessage(e: Exception): String {
    if (e is KeyPermanentlyInvalidatedException) {
        return "A fingerprint was added or removed on this phone, which locks credentials saved with " +
            "Biometric Unlock for good. Edit the host and enter its password or key again."
    }
    val detail = e.message
    if (detail != null && (e is IllegalStateException || e is BiometricAuthException)) return detail
    return "Couldn't unlock this host's saved credential. Edit the host and enter its password or key again." +
            detail?.let { " ($it)" }.orEmpty()
}
