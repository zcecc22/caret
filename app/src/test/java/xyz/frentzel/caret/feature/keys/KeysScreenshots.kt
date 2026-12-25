package xyz.frentzel.caret.feature.keys

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.dao.SqliteCredentialDao
import xyz.frentzel.caret.core.db.dao.SqliteHostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.ssh.HardwareKeyLevel
import xyz.frentzel.caret.ssh.HardwareKeyState
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.SignatureHistory
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.openedScreenshot
import xyz.frentzel.caret.testing.screenshot
import xyz.frentzel.caret.testing.testBackend

/** The Keys screen with two keys, for design review (see testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class KeysScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    private val db = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)

    @After
    fun close() = db.close()

    @Test
    fun keys() {
        val credentials = SqliteCredentialDao(db)
        runBlocking {
            // Throwaway public keys, made for this picture; no private part is stored.
            credentials.insert(key("Laptop", "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI"))
            credentials.insert(
                key(
                    "Deploy",
                    "ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBIqClmMw4wuBic6i/B00jHq/5Bis3SwcjSMBNgjLmc471uvF+qHuzM3YtyokU11S7da6P74Yu9KxcyZBPceeRRo=",
                ),
            )
        }
        // The servers Home shows, all signing in with Laptop: the gallery tells one story.
        runBlocking {
            SampleData.hosts.forEach { SqliteHostDao(db).insert(it) }
        }
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.screenshot("keys") {
            KeysScreen(
                onBack = {}, credentialDao = credentials, credentialVault = vault, hostDao = SqliteHostDao(db),
                keyFormats = testBackend.keyFormats, biometricGate = BiometricGate(), securityKeyGate = SecurityKeyGate(5_000), onHistory = { _, _ -> },
            )
        }
    }

    private fun key(label: String, publicKey: String) = CredentialEntity(
        type = CredentialType.PRIVATE_KEY.name, label = label, keystoreAlias = null, secretIv = null,
        secretCiphertext = null, passphraseIv = null, passphraseCiphertext = null, publicKeyText = publicKey, createdAt = 0,
        confirmEachSignature = true,
    )

    @Test
    fun hardware() = compose.screenshot("keys-hardware") {
        KeyCard(
            key = key("Work", "ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBIqClmMw4wuBic6i/B00jHq/5Bis3SwcjSMBNgjLmc471uvF+qHuzM3YtyokU11S7da6P74Yu9KxcyZBPceeRRo=")
                .copy(type = CredentialType.HARDWARE_KEY.name, keystoreAlias = "a"),
            hardware = mapOf("a" to HardwareKeyState(HardwareKeyLevel.STRONGBOX, needsFingerprint = true, hasProof = true)),
            usage = "Used by 1 server", onCopy = {}, onShare = {}, onConfirmSignatures = {}, onRename = {}, onHistory = {}, onShareProof = {}, onDelete = {},
        )
    }

    @Test
    fun empty() {
        val credentials = SqliteCredentialDao(db)
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.screenshot("keys-empty") {
            KeysScreen(
                onBack = {}, credentialDao = credentials, credentialVault = vault, hostDao = SqliteHostDao(db),
                keyFormats = testBackend.keyFormats, biometricGate = BiometricGate(), securityKeyGate = SecurityKeyGate(5_000), onHistory = { _, _ -> },
            )
        }
    }

    /** One sample Key, on no server, so "Remove Unused Keys" has something to list. */
    private fun withKeys(name: String, popup: Boolean = false, act: androidx.compose.ui.test.junit4.ComposeContentTestRule.() -> Unit) {
        val credentials = SqliteCredentialDao(db)
        runBlocking {
            credentials.insert(key("Laptop", "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI"))
        }
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.openedScreenshot(name, popup = popup, act = act) {
            KeysScreen(
                onBack = {}, credentialDao = credentials, credentialVault = vault, hostDao = SqliteHostDao(db),
                keyFormats = testBackend.keyFormats, biometricGate = BiometricGate(), securityKeyGate = SecurityKeyGate(5_000), onHistory = { _, _ -> },
            )
        }
    }

    @Test
    fun addMenu() = withKeys("keys-add-menu", popup = true) { onNodeWithContentDescription("Add Key").performClick() }

    @Test
    fun generate() = withKeys("dialog-generate-key") {
        onNodeWithContentDescription("Add Key").performClick()
        onNodeWithText("Generate a Key").performClick()
    }

    @Test
    fun import() = withKeys("dialog-import-key") {
        onNodeWithContentDescription("Add Key").performClick()
        onNodeWithText("Import a Key").performClick()
    }

    @Test
    fun keyMenu() = withKeys("keys-key-menu", popup = true) { onNodeWithContentDescription("More for Laptop").performClick() }

    @Test
    fun history() {
        val laptop = SshPublicKey.fromLine("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI")!!
        var now = java.time.LocalDateTime.of(2026, 12, 24, 18, 12).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val history = SignatureHistory(java.io.File.createTempFile("history", null).also { it.deleteOnExit() }) { now }
        fun at(minutes: Int, purpose: String, by: String?, signed: Boolean = true, command: String? = null) {
            now += minutes * 60_000L
            history.record(laptop, purpose, by, signed, command)
        }
        at(0, "Authentication to alice@nas.lan:22", null)
        at(4, "Git data", "nas.lan", command = "git rebase -S main")
        at(1, "Git data", "nas.lan", command = "git rebase -S main")
        at(2, "Authentication to github.com as git", "nas.lan", command = "git push github main")
        at(900, "Unidentified data", "build.example.com", signed = false)
        at(3, "Authentication to alice@nas.lan:22", null)
        compose.screenshot("signature-history") {
            SignatureHistoryScreen(history, laptop.sha256Fingerprint, "Laptop", onBack = {})
        }
    }

    @Test
    fun rename() = withKeys("dialog-rename-key") {
        onNodeWithContentDescription("More for Laptop").performClick()
        onNodeWithText("Rename").performClick()
    }

    @Test
    fun delete() = withKeys("dialog-delete-key") {
        onNodeWithContentDescription("More for Laptop").performClick()
        onNodeWithText("Delete").performClick()
    }

    @Test
    fun removeUnused() = withKeys("dialog-remove-unused") {
        waitUntil(5_000) { onAllNodesWithContentDescription("More Options").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("More Options").performClick()
        onNodeWithText("Remove Unused Keys").performClick()
    }
}
