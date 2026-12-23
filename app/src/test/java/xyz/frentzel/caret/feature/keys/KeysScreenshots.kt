package xyz.frentzel.caret.feature.keys

import xyz.frentzel.caret.core.db.dao.SqliteGroupDao
import xyz.frentzel.caret.testing.SampleData
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import xyz.frentzel.caret.testing.openedScreenshot
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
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
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.dao.SqliteCredentialDao
import xyz.frentzel.caret.core.db.dao.SqliteHostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.assumeScreenshots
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
            SampleData.groups.forEach { SqliteGroupDao(db).insert(it) }
            SampleData.hosts.forEach { SqliteHostDao(db).insert(it) }
        }
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.screenshot("keys") {
            KeysScreen(
                onBack = {}, credentialDao = credentials, credentialVault = vault, hostDao = SqliteHostDao(db),
                keyFormats = testBackend.keyFormats, biometricGate = BiometricGate(), securityKeyGate = SecurityKeyGate(5_000),
            )
        }
    }

    private fun key(label: String, publicKey: String) = CredentialEntity(
        type = CredentialType.PRIVATE_KEY.name, label = label, keystoreAlias = null, secretIv = null,
        secretCiphertext = null, passphraseIv = null, passphraseCiphertext = null, publicKeyText = publicKey, createdAt = 0,
    )

    @Test
    fun empty() {
        val credentials = SqliteCredentialDao(db)
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.screenshot("keys-empty") {
            KeysScreen(
                onBack = {}, credentialDao = credentials, credentialVault = vault, hostDao = SqliteHostDao(db),
                keyFormats = testBackend.keyFormats, biometricGate = BiometricGate(), securityKeyGate = SecurityKeyGate(5_000),
            )
        }
    }

    /** One sample Key, on no server, so "Remove unused Keys" has something to list. */
    private fun withKeys(name: String, popup: Boolean = false, act: androidx.compose.ui.test.junit4.ComposeContentTestRule.() -> Unit) {
        val credentials = SqliteCredentialDao(db)
        runBlocking {
            credentials.insert(key("Laptop", "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI"))
        }
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        compose.openedScreenshot(name, popup = popup, act = act) {
            KeysScreen(
                onBack = {}, credentialDao = credentials, credentialVault = vault, hostDao = SqliteHostDao(db),
                keyFormats = testBackend.keyFormats, biometricGate = BiometricGate(), securityKeyGate = SecurityKeyGate(5_000),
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
    fun signatureMenu() = withKeys("keys-signature-menu", popup = true) { onNodeWithText("Confirm Signatures").performClick() }

    @Test
    fun keyMenu() = withKeys("keys-key-menu", popup = true) { onNodeWithContentDescription("More for Laptop").performClick() }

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
        waitUntil(5_000) { onAllNodesWithContentDescription("More options").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("More options").performClick()
        onNodeWithText("Remove unused Keys").performClick()
    }
}
