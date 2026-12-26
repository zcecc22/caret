package xyz.frentzel.caret.core.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.ssh.HostVerificationRequest
import xyz.frentzel.caret.ssh.TrustedHostKey
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HostVerificationDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private fun changed(host: String) = HostVerificationRequest(
        sessionId = 1, sessionLabel = "deploy@$host", hostname = host, keyType = "ssh-ed25519",
        fingerprint = SampleData.ED25519_FINGERPRINT, isMismatch = true, decide = {},
    )

    /** Two servers' Host Keys changed at once: the word typed for the first must not unlock the second. */
    @Test
    fun `a typed OVERRIDE is for one request only`() {
        var request by mutableStateOf(changed("one.example.com"))
        compose.setContent { HostVerificationDialog(request) }
        compose.onNode(hasSetTextAction()).performTextInput("OVERRIDE")
        compose.onNodeWithText("Connect Anyway").assertIsEnabled()
        request = changed("two.example.com")
        compose.waitForIdle()
        compose.onNodeWithText("Connect Anyway").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w640dp-h320dp-land")
    fun `a changed Host Key can be read and answered with the phone sideways`() {
        val request = changed("one.example.com").copy(
            previousKeys = listOf(TrustedHostKey("ssh-ed25519", SampleData.ED25519_FINGERPRINT), TrustedHostKey("ssh-rsa", SampleData.ED25519_FINGERPRINT)),
        )
        compose.setContent { CaretTheme { HostVerificationDialog(request) } }
        compose.onNode(hasSetTextAction()).performScrollTo().assertIsDisplayed()
    }
}
