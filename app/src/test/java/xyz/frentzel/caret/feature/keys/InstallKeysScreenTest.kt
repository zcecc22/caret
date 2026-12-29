package xyz.frentzel.caret.feature.keys

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyCheckResult
import xyz.frentzel.caret.ssh.KeyInstaller
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.SignatureLog
import xyz.frentzel.caret.ssh.generateKeyPair

/** From the screen to the server's file and back to the saved server. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w412dp-h1800dp")
@ConscryptMode(ConscryptMode.Mode.OFF)
class InstallKeysScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val server = TestSshServer()
    @get:Rule val dir = TemporaryFolder()

    private val db = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)
    private val gate = HostVerificationGate()
    private val answerer = HostKeyAnswerer(gate)
    private val installs = KeyInstalls()
    private val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "laptop")
    private val keysFile get() = File(server.home, ".ssh/authorized_keys")
    private var shown by mutableStateOf(true)
    private var passwordId = 0L
    private var keyId = 0L
    private var hostId = 0L

    private val vault = object : CredentialVault(VaultCrypto(), db.credentialDao, BiometricGate(), KeyboardInteractiveGate(), SignatureGate()) {
        override suspend fun resolve(credentialId: Long, activity: ComponentActivity?): AuthMethod =
            if (credentialId == keyId) AuthMethod.PrivateKey(key.privateKeyPem, null) else AuthMethod.Password("pw")
    }

    private fun sealed(type: CredentialType, label: String, publicKey: String?) = CredentialEntity(
        type = type.name, label = label, keystoreAlias = "a", secretIv = ByteArray(12), secretCiphertext = ByteArray(32),
        passphraseIv = null, passphraseCiphertext = null, publicKeyText = publicKey, createdAt = 0,
    )

    @Before
    fun setUp() = runBlocking {
        server.home = dir.newFolder("home")
        server.passwords["root"] = "pw"
        passwordId = db.credentialDao.insert(sealed(CredentialType.PASSWORD, "pw", null))
        keyId = db.credentialDao.insert(sealed(CredentialType.PRIVATE_KEY, "laptop", key.publicKeyLine))
        hostId = db.hostDao.insert(SampleData.host(0, "Router", "127.0.0.1", "root", server.port).copy(credentialId = passwordId))
        db.hostDao.insert(SampleData.host(0, "Other", "127.0.0.1", "nobody", 1).copy(credentialId = passwordId))
        Unit
    }

    @After
    fun close() {
        shown = false
        compose.waitForIdle()
        answerer.close()
        db.close()
    }

    private fun show(startOn: Long?) {
        val installer = KeyInstaller(testBackend, KeyboardInteractiveGate(), gate, SignatureLog.None) { verifierIn(dir.root, gate, it) }
        val hostsFlow = db.hostDao.observeAll()
        compose.setContent {
            val hosts by hostsFlow.collectAsState(emptyList())
            if (shown) InstallKeysScreen(
                installs = installs, keyId = startOn, hosts = hosts, credentialDao = db.credentialDao, onBack = {},
                onCheck = { targets -> installs.check(targets) { host, asking -> checkOn(host, asking, db.hostDao, vault, installer) } },
                onInstall = { targets, edit, signInWith ->
                    installs.install(targets) { host, seen, asking -> installOn(host, seen, edit, signInWith, asking, db.hostDao, db.credentialDao, vault, installer) }
                },
            )
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Router").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun act(action: String) = compose.onNodeWithText(action).performScrollTo().performClick()

    /** Lets the main thread run meanwhile, where the installation reports back. */
    private fun await(done: () -> Boolean) = compose.waitUntil(20_000) {
        shadowOf(Looper.getMainLooper()).idle()
        done()
    }

    private fun check() {
        compose.onNodeWithText("Check Servers").performScrollTo().performClick()
        await { !installs.running }
        compose.waitForIdle()
    }

    private fun replace() {
        check()
        compose.onNodeWithText("Replace All Keys").performScrollTo().performClick()
        compose.onNodeWithText("Change 1 Server").performClick()
        await { !installs.running }
        compose.waitForIdle()
    }

    private fun host() = runBlocking { db.hostDao.getById(hostId)!! }

    @Test
    fun `a saved Key goes on the server, which then signs in with it`() {
        show(keyId)
        act("Replace All")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("1 PUBLIC KEY").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Router").performClick()
        compose.onNodeWithText("Sign In with this Key from now on").performScrollTo().performClick()
        replace()
        compose.onNodeWithText("Done. The Keys are in ${keysFile.path}.").assertExists()
        assertEquals(key.publicKeyLine, keysFile.readText().trim())
        assertEquals(keyId, host().credentialId)
        await { server.openSessions == 0 }
        // Another server still signs in with that Password.
        assertEquals(passwordId, runBlocking { db.credentialDao.getById(passwordId) }?.id)
    }

    @Test
    fun `what goes is shown before anything is replaced, and nothing can be replaced unread`() {
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText("${SampleData.ED25519} backup job\n")
        show(keyId)
        act("Replace All")
        compose.onNodeWithText("Router").performClick()
        compose.onNodeWithText("Replace All Keys").assertIsNotEnabled()
        check()
        compose.onNodeWithText("Removes 1 Key, adds 1 Key. File: ${keysFile.path}").assertExists()
        compose.onNodeWithText("Removes backup job").assertExists()
        compose.onNodeWithText(SampleData.ED25519_FINGERPRINT, substring = true).assertExists()
        compose.onNodeWithText("Adds laptop").assertExists()
        assertEquals("${SampleData.ED25519} backup job\n", keysFile.readText())
        compose.onNodeWithText("Replace All Keys").performScrollTo().performClick()
        compose.onNodeWithText("Router: removes 1 Key, adds 1 Key", substring = true).assertExists()
    }

    @Test
    fun `one saved Key is added by default, and the others stay`() {
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText("${SampleData.ED25519} backup job\n")
        show(keyId)
        act("Router")
        check()
        compose.onNodeWithText("Adds 1 Key. File: ${keysFile.path}").assertExists()
        act("Add Key")
        compose.onNodeWithText("Router: adds 1 Key").assertExists()
        compose.onNodeWithText("Change 1 Server").performClick()
        await { !installs.running }
        assertEquals("${SampleData.ED25519} backup job\n${key.publicKeyLine}\n", keysFile.readText())
        check()
        compose.onNodeWithText("Already there. File: ${keysFile.path}").assertExists()
        compose.onNodeWithText("Add Key").assertIsNotEnabled()
    }

    @Test
    fun `replacing everything, chosen for a pasted File, isn't carried over to one Key`() {
        show(null)
        act("Replace All")
        act("One Key")
        compose.onNodeWithText("Add Key").assertExists()
        compose.onNodeWithText("Replace All Keys").assertDoesNotExist()
    }

    @Test
    fun `a Key that is only on the servers can be picked there and removed`() {
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText("${SampleData.ED25519} lost phone\n${SampleData.ECDSA} laptop\n")
        show(null)
        act("One Key")
        act("Remove")
        act("Router")
        check()
        compose.onNodeWithText("Has 2 Keys. File: ${keysFile.path}").assertExists()
        compose.onNodeWithText("Remove Key").assertIsNotEnabled()
        act("Pick a Key")
        compose.onNodeWithText("On a Server: lost phone").performClick()
        compose.onNodeWithText("Removes 1 Key. File: ${keysFile.path}").assertExists()
        compose.onNodeWithText("Sign In with this Key from now on").assertDoesNotExist()
        act("Remove Key")
        compose.onNodeWithText("Change 1 Server").performClick()
        await { !installs.running }
        assertEquals("${SampleData.ECDSA} laptop\n", keysFile.readText())
    }

    @Test
    fun `a server with the same Keys is up to date, and has nothing to replace`() {
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText(key.publicKeyLine + "\n")
        show(keyId)
        act("Replace All")
        compose.onNodeWithText("Router").performClick()
        check()
        compose.onNodeWithText("Up to date. File: ${keysFile.path}").assertExists()
        compose.onNodeWithText("Replace All Keys").assertIsNotEnabled()
        // Its login can still change.
        compose.onNodeWithText("Sign In with this Key from now on").performScrollTo().performClick()
        compose.onNodeWithText("Replace All Keys").assertIsEnabled()
    }

    @Test
    fun `leaving after a check lets its connections go`() {
        show(keyId)
        compose.onNodeWithText("Router").performClick()
        check()
        assertEquals(1, server.openSessions)
        installs.close()
        assertTrue(installs.progress.isEmpty())
        await { server.openSessions == 0 }
    }

    @Test
    fun `a check left behind ends without taking what the next visit pasted`() {
        val host = runBlocking { db.hostDao.getById(hostId)!! }
        val answer = kotlinx.coroutines.CompletableDeferred<KeyCheckResult>()
        installs.check(listOf(host, host.copy(id = 99))) { _, _ -> answer.await() }
        await { installs.progress[hostId] == InstallProgress.Running }
        installs.close()
        installs.pasted = SampleData.ED25519
        answer.complete(KeyCheckResult.Failed("late"))
        await { !installs.running }
        assertTrue(installs.progress.isEmpty())
        assertEquals(SampleData.ED25519, installs.pasted)
        installs.close()
        assertEquals("", installs.pasted)
    }

    @Test
    fun `all servers are picked at once`() {
        show(keyId)
        compose.onNodeWithText("All Servers").performClick()
        check()
        assertEquals(2, installs.progress.size)
    }

    @Test
    fun `left alone, the saved login stays`() {
        show(keyId)
        act("Replace All")
        compose.onNodeWithText("Router").performClick()
        compose.onNodeWithText("Other").performClick()
        replace()
        compose.onNodeWithText("Done. The Keys are in ${keysFile.path}. Caret signs in with a Password here, so no Key was tested.").assertExists()
        compose.onNodeWithText("Not checked. Could not reach the Server", substring = true).assertExists()
        assertEquals(passwordId, host().credentialId)
    }

    private val paste get() = compose.onNodeWithText("Paste an authorized_keys File")

    @Test
    fun `a pasted File is shown before it can be installed, and replaces the old one by default`() {
        show(null)
        compose.onNodeWithText("Router").performClick()
        compose.onNodeWithText("Replace All Keys").assertIsNotEnabled()
        paste.performTextReplacement("${SampleData.ED25519} phone\r\nrestrict ${SampleData.ECDSA} ci")
        compose.onNodeWithText("2 PUBLIC KEYS").assertExists()
        compose.onNodeWithText(SampleData.ED25519_FINGERPRINT, substring = true).assertExists()
        compose.onNodeWithText("Options: restrict", substring = true).assertExists()
        replace()
        assertEquals("${SampleData.ED25519} phone\nrestrict ${SampleData.ECDSA} ci\n", keysFile.readText())
    }

    /** Pastes two Keys, does [action] with [button] and returns the server's new File. */
    private fun changeWithPasted(before: String, action: String, button: String): String {
        keysFile.parentFile!!.mkdirs()
        keysFile.writeText(before)
        show(null)
        paste.performTextReplacement("# ours\n${SampleData.ED25519} phone\n${SampleData.ECDSA} ci\n")
        act(action)
        act("Router")
        check()
        act(button)
        compose.onNodeWithText("Change 1 Server").performClick()
        await { !installs.running }
        return keysFile.readText()
    }

    @Test
    fun `pasted Keys can be added, and the others stay`() {
        val before = "# mine\n${key.publicKeyLine}\n${SampleData.ED25519} old name\n"
        assertEquals("$before${SampleData.ECDSA} ci\n", changeWithPasted(before, "Add", "Add Keys"))
    }

    @Test
    fun `pasted Keys can be removed, and the others stay`() {
        val before = "# mine\n${SampleData.ED25519} old name\n${key.publicKeyLine}\nrestrict ${SampleData.ECDSA}\n"
        assertEquals("# mine\n${key.publicKeyLine}\n", changeWithPasted(before, "Remove", "Remove Keys"))
    }

    @Test
    fun `a pasted line that isn't a Key is named, and nothing can be changed until it is gone`() {
        show(null)
        act("Router")
        check()
        paste.performTextReplacement("${SampleData.ED25519} phone\nhello")
        compose.onNodeWithText("Line 2 is not a Public Key", substring = true).assertExists()
        compose.onNodeWithText("Replace All Keys").assertIsNotEnabled()
        paste.performTextReplacement("${SampleData.ED25519} phone")
        compose.onNodeWithText("Line 2 is not a Public Key", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Replace All Keys").assertIsEnabled()
    }

    @Test
    fun `without a server it says so`() {
        compose.setContent {
            if (shown) InstallKeysScreen(installs, null, emptyList(), db.credentialDao, onCheck = {}, onInstall = { _, _, _ -> }, onBack = {})
        }
        compose.onNodeWithText("No Servers yet").assertExists()
    }
}
