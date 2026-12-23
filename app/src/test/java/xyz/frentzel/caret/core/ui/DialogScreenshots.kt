package xyz.frentzel.caret.core.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.feature.home.QuickConnectTarget
import xyz.frentzel.caret.feature.keys.ResidentKeysDialog
import xyz.frentzel.caret.ssh.HostVerificationRequest
import xyz.frentzel.caret.ssh.KeyboardInteractivePrompt
import xyz.frentzel.caret.ssh.fido.ResidentKey
import xyz.frentzel.caret.ssh.fido.SecurityKeyPrompt
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.dialogScreenshot

/** Every prompt the app raises, with sample data, for the gallery (see testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class DialogScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    private fun hostKey(mismatch: Boolean) = HostVerificationRequest(
        sessionId = 1, sessionLabel = "deploy@prod.example.com", hostname = "prod.example.com",
        keyType = "ssh-ed25519", fingerprint = SampleData.ED25519_FINGERPRINT, isMismatch = mismatch, decide = {},
    )

    @Test
    fun hostKeyNew() = compose.dialogScreenshot("dialog-host-key-new") { HostVerificationDialog(hostKey(false)) }

    @Test
    fun hostKeyChanged() = compose.dialogScreenshot("dialog-host-key-changed") { HostVerificationDialog(hostKey(true)) }

    @Test
    fun keyboardInteractive() = compose.dialogScreenshot("dialog-keyboard-interactive") {
        KeyboardInteractiveDialog(
            KeyboardInteractivePrompt(
                sessionLabel = "deploy@prod.example.com", name = "", instruction = "",
                prompt = "Verification code:", echo = true, respond = {},
            ),
        )
    }

    @Test
    fun quickConnectPassword() = compose.dialogScreenshot("dialog-quick-connect-password") {
        QuickConnectPasswordDialog(QuickConnectTarget("ops", "db.example.com", 22), onCancel = {}, onConnect = { _, _ -> })
    }

    @Test
    fun quickConnectSavedHost() = compose.dialogScreenshot("dialog-quick-connect-saved") {
        QuickConnectSavedHostDialog(
            QuickConnectTarget("deploy", "prod.example.com", 22), matches = SampleData.hosts.take(1),
            onUseSaved = {}, onEnterPassword = {}, onCancel = {},
        )
    }

    @Test
    fun agentForwarding() = compose.dialogScreenshot("dialog-agent-forwarding") {
        AgentForwardingDialog(
            hostName = "Production",
            keys = listOf(SampleData.key(1, "Laptop", SampleData.ED25519), SampleData.key(2, "Deploy", SampleData.ECDSA)),
            onForward = {}, onWithoutForwarding = {},
        )
    }

    @Test
    fun securityKeyTouch() = compose.dialogScreenshot("dialog-security-key-touch") {
        SecurityKeyDialog(SecurityKeyPrompt.Touch("Sign in to prod.example.com"), onPin = {}, onCancel = {})
    }

    @Test
    fun securityKeyPin() = compose.dialogScreenshot("dialog-security-key-pin") {
        SecurityKeyDialog(SecurityKeyPrompt.Pin("Sign in to prod.example.com", retries = 7, wrong = false), onPin = {}, onCancel = {})
    }

    @Test
    fun residentKeys() = compose.dialogScreenshot("dialog-resident-keys") {
        ResidentKeysDialog(
            found = listOf(
                ResidentKey("ssh:", "alice", "sk-ssh-ed25519@openssh.com", privateKeyText = "", publicKeyLine = SampleData.SK_ED25519),
                ResidentKey("ssh:work", null, "sk-ssh-ed25519@openssh.com", privateKeyText = "", publicKeyLine = SampleData.SK_ED25519),
            ),
            alreadySaved = emptySet(), onDismiss = {}, onImport = {},
        )
    }
}
