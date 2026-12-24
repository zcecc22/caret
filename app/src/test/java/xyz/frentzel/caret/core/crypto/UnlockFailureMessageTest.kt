package xyz.frentzel.caret.core.crypto

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.security.GeneralSecurityException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockFailureMessageTest {
    @Test
    fun `the app's own refusals and biometric errors pass through`() {
        assertEquals("Edit the host.", unlockFailureMessage(IllegalStateException("Edit the host.")))
        assertEquals("Too many attempts", unlockFailureMessage(BiometricAuthException(7, "Too many attempts")))
    }

    @Test
    fun `a keystore message gets a sentence that says what to do`() {
        val message = unlockFailureMessage(GeneralSecurityException("Key permanently invalidated"))
        assertTrue(message.startsWith("Couldn't unlock this server's saved Credential. Edit the server"))
        assertTrue(message.endsWith("(Key permanently invalidated)"))
    }

    @Test
    fun `an invalidated biometric key says why and what to do`() {
        val message = unlockFailureMessage(KeyPermanentlyInvalidatedException())
        assertTrue(message.startsWith("A fingerprint was added or removed"))
        assertTrue(message.endsWith("enter its Password or Key again."))
    }
}
