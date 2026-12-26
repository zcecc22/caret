package xyz.frentzel.caret.feature.host

import android.app.Application
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.testing.testBackend

/** The editor's Password and Passphrase fields. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@OptIn(ExperimentalTestApi::class)
class HostEditorSecretsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val db = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)
    private val form = HostEditorState(HostDraft(null, null.formFields()))

    @After
    fun close() = db.close()

    private fun show(kind: AuthKind) {
        form.pickAuthKind(kind, null)
        val vault = CredentialVault(VaultCrypto(), db.credentialDao, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.setContent {
            Column {
                SignInFields(form, emptyList(), emptyList(), testBackend.keyFormats, vault, compose.activity)
            }
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun type(field: String) {
        field(field).performClick()
        field(field).performTextInput("hunter2")
        field(field).performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
    }

    /** What the keyboard is told about the focused field. */
    private fun inputType(): Int {
        fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } }.orEmpty())
        return compose.runOnIdle {
            views(compose.activity.window.decorView).firstNotNullOf { v ->
                EditorInfo().takeIf { v.onCreateInputConnection(it) != null }
            }.inputType
        }
    }

    private fun assertSecret() =
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, inputType() and InputType.TYPE_MASK_VARIATION)

    @Test
    fun `Enter adds nothing to a Password`() {
        show(AuthKind.PASSWORD)
        type("Password")
        assertEquals("hunter2", form.password)
        assertSecret()
    }

    /** Otherwise the keyboard may suggest it, and remember it. */
    @Test
    fun `the keyboard is told that a Passphrase is a secret`() {
        show(AuthKind.IMPORT_KEY)
        type("Passphrase (if encrypted)")
        assertEquals("hunter2", form.importedPassphrase)
        assertSecret()
    }

    @Test
    fun `an error goes once what it was about is replaced`() {
        form.error = "That File is larger than 1 MB: not a Key or Certificate"
        form.importKey("a Key")
        assertEquals(null, form.error)
        form.error = "Could not save the Key"
        form.generatedKeySaved(1)
        assertEquals(null, form.error)
    }
}
