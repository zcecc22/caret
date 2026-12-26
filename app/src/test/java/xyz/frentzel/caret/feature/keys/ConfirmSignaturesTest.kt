package xyz.frentzel.caret.feature.keys

import android.app.Application
import android.hardware.biometrics.BiometricManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.crypto.hasBiometric
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.testing.testBackend

/** The switch: on for a new Key, and off only with a fingerprint. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [ConfirmSignaturesTest.Sensor::class])
@ConscryptMode(ConscryptMode.Mode.OFF)
class ConfirmSignaturesTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val app = RuntimeEnvironment.getApplication()
    private val db = CaretDatabase(app, name = null)

    private var shown by mutableStateOf(true)

    /** The screen first: it reads the database for as long as it is there. */
    @After
    fun close() {
        shown = false
        compose.waitForIdle()
        db.close()
    }

    private fun phoneAnswers(code: Int) {
        Sensor.answer = code
    }

    /** Robolectric has none of its own. */
    @Implements(BiometricManager::class)
    class Sensor {
        @Implementation
        fun canAuthenticate(@Suppress("UNUSED_PARAMETER") authenticators: Int): Int = answer

        companion object {
            var answer = BiometricManager.BIOMETRIC_SUCCESS
        }
    }

    private val vault = CredentialVault(
        VaultCrypto(), db.credentialDao, BiometricGate(), KeyboardInteractiveGate(), SignatureGate(), canConfirm = app::hasBiometric,
    )

    private fun newKey(): Long = runBlocking { vault.storeHardwareKey("alias", "ecdsa-sha2-nistp256 AAAA", "Laptop") }

    private fun confirms(id: Long) = runBlocking { db.credentialDao.getById(id)!!.confirmEachSignature }

    private fun showKeys() = compose.setContent {
        if (shown) KeysScreen(
            credentialDao = db.credentialDao, hostDao = db.hostDao, credentialVault = vault, keyFormats = testBackend.keyFormats,
            biometricGate = BiometricGate(), onBack = {}, securityKeyGate = SecurityKeyGate(5_000), onHistory = { _, _ -> }, onInstall = {},
        )
    }

    private fun switch() = compose.onNodeWithText("Confirm Signatures")

    @Test
    fun `a new Key asks, unless the phone has nothing to ask for`() {
        phoneAnswers(BiometricManager.BIOMETRIC_SUCCESS)
        assertEquals(true, confirms(newKey()))
        phoneAnswers(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE)
        assertEquals("only busy", true, confirms(newKey()))
        phoneAnswers(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
        assertEquals(false, confirms(newKey()))
    }

    @Test
    fun `turning it off waits for the fingerprint`() {
        phoneAnswers(BiometricManager.BIOMETRIC_SUCCESS)
        val id = newKey()
        showKeys()
        compose.waitForIdle()
        switch().assertIsOn().performClick()
        compose.waitForIdle()
        switch().assertIsOn()
        assertEquals(true, confirms(id))
    }

    @Test
    fun `turning it on needs a fingerprint set up`() {
        phoneAnswers(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED)
        val id = newKey()
        showKeys()
        compose.waitForIdle()
        switch().assertIsOff().performClick()
        compose.onNodeWithText("Set up a fingerprint first.").assertExists()
        assertEquals(false, confirms(id))
        phoneAnswers(BiometricManager.BIOMETRIC_SUCCESS)
        switch().performClick()
        compose.waitUntil(5_000) { confirms(id) }
    }
}
