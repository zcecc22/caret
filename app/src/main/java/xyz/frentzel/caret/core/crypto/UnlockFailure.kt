package xyz.frentzel.caret.core.crypto

import android.security.keystore.KeyPermanentlyInvalidatedException

/**
 * The app's own refusals ([IllegalStateException]) and the system's biometric prompt errors are
 * already written for a person. Anything else is a keystore or crypto message that doesn't say what
 * to do, and re-entering the secret reseals it.
 */
fun unlockFailureMessage(e: Exception): String {
    if (e is KeyPermanentlyInvalidatedException) {
        return "A fingerprint was added or removed on this phone, which locks Credentials saved with " +
            "Biometric Unlock for good. Edit the server and enter its Password or Key again."
    }
    val detail = e.message
    if (detail != null && (e is IllegalStateException || e is BiometricAuthException)) return detail
    return "Couldn't unlock this server's saved Credential. Edit the server and enter its Password or Key again." +
            detail?.let { " ($it)" }.orEmpty()
}
