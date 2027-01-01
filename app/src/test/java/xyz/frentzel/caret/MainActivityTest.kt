package xyz.frentzel.caret

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.AgentKey
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.ProxyHop
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.waitFor

/** The app as Android starts it, with its real object graph. */
@RunWith(RobolectricTestRunner::class)
@Config(application = CaretApplication::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class MainActivityTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<CaretApplication>()
    private val manager get() = app.container.sessionManager

    @After
    fun close() = manager.disconnectAll()

    private fun openSession(name: String) =
        manager.openSession(ConnectionSpec(name, 1, "alice", AuthMethod.Password("x"), hostId = null))

    private val terminal get() = compose.onNodeWithContentDescription("Terminal, ", substring = true)

    @Test
    fun `the notification opens the Sessions once, not again on each rotation`() {
        openSession("127.0.0.1")
        val tap = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SESSIONS, true)
        ActivityScenario.launch<MainActivity>(tap).use { activity ->
            compose.waitForIdle()
            terminal.assertExists()
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("Servers").assertExists()
            activity.recreate()
            compose.waitForIdle()
            terminal.assertDoesNotExist()
        }
    }

    @Test
    fun `a notification opens the Session it is about, also after switching away from it`() {
        openSession("127.0.0.1")
        val second = openSession("127.0.0.2")
        val third = openSession("127.0.0.3")
        fun tap(id: Long) = Intent(app, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_SESSIONS, true).putExtra(MainActivity.EXTRA_SESSION_ID, id)
        ActivityScenario.launch<MainActivity>(tap(second)).use { activity ->
            compose.waitForIdle()
            assertEquals(second, manager.shownSessionId)
            compose.onNodeWithContentDescription("3 Sessions", substring = true).performClick()
            compose.waitForIdle()
            compose.onNodeWithText("127.0.0.3").performClick()
            compose.waitForIdle()
            assertEquals(third, manager.shownSessionId)
            activity.onActivity { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, tap(second)) }
            compose.waitForIdle()
            assertEquals(second, manager.shownSessionId)
        }
    }

    /** The ongoing notification names no Session. */
    @Test
    fun `the notification for all Sessions opens the one shown last`() {
        val first = openSession("127.0.0.1")
        val second = openSession("127.0.0.2")
        val all = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SESSIONS, true)
        ActivityScenario.launch<MainActivity>(Intent(all).putExtra(MainActivity.EXTRA_SESSION_ID, first)).use { activity ->
            compose.waitForIdle()
            compose.onNodeWithContentDescription("2 Sessions", substring = true).performClick()
            compose.waitForIdle()
            compose.onNodeWithText("127.0.0.2").performClick()
            compose.waitForIdle()
            assertEquals(second, manager.shownSessionId)
            activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            terminal.assertDoesNotExist()
            activity.onActivity { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, all) }
            compose.waitForIdle()
            assertEquals(second, manager.shownSessionId)
        }
    }

    @Test
    fun `two quick taps on a server open one Session`() {
        val host = runBlocking {
            val login = app.container.credentialVault.storeKeyboardInteractive(null)
            val row = HostEntity(label = "nas", hostname = "127.0.0.1", port = 1, username = "alice", credentialId = login, createdAt = 0)
            row.copy(id = app.container.hostDao.insert(row))
        }
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            val opened = mutableListOf<Long>()
            lateinit var connector: ServerConnector
            activity.onActivity {
                connector = ServerConnector(app.container, it, kotlinx.coroutines.MainScope(), opened::add) { title, message -> error("$title: $message") }
                connector.connect(host)
                connector.connect(host)
            }
            waitFor(message = "no Session") { compose.waitForIdle(); opened.isNotEmpty() }
            repeat(20) { Thread.sleep(20); compose.waitForIdle() }
            assertEquals(1, manager.summaries.value.size)
            // Only while the first is on its way: another one can be opened after.
            activity.onActivity { connector.connect(host) }
            waitFor(message = "no second Session") { compose.waitForIdle(); opened.size == 2 }
        }
    }

    /** Records what it is told to dial, and connects until it is told to end. */
    private class RecordedConnection(app: CaretApplication, val dialled: MutableList<RecordedConnection>, val ended: (Boolean) -> Unit) :
        SshConnection(CoroutineScope(SupervisorJob()), app, app.container.sshBackend, ended) {
        var port = 0
        var keys = emptyList<String>()
        var asking = emptyList<String>()

        override suspend fun connect(
            host: String, port: Int, username: String, authMethod: AuthMethod, hostKeyVerifier: HostKeyCheck, cols: Int, rows: Int,
            cellWidthPx: Int, cellHeightPx: Int, hops: List<ProxyHop>, agentKeys: List<AgentKey>, policy: CryptoPolicy,
        ) {
            this.port = port
            keys = agentKeys.map { it.label }
            asking = agentKeys.filter { it.signApproval != null }.map { it.label }
            dialled += this
        }
    }

    /** Retry used to dial the server as it was when the Session was opened, and forward what was picked then. */
    @Test
    fun `Retry uses the server as it is saved now, and never forwards a Key it no longer does`() {
        val dao = app.container.hostDao
        val (host, ids) = runBlocking {
            val vault = app.container.credentialVault
            val login = vault.storeKeyboardInteractive(null)
            val ids = List(3) { app.container.credentialDao.insert(storedKey("key$it")) }
            val row = HostEntity(hostname = "127.0.0.1", label = "nas", port = 1, username = "alice", credentialId = login, createdAt = 0,
                agentForwarding = true, agentKeyIds = ids)
            row.copy(id = dao.insert(row)) to ids
        }
        val pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val signer = JcaSigner(pair.private, SshPublicKey.of(pair.public))
        val dialled = java.util.concurrent.CopyOnWriteArrayList<RecordedConnection>()
        val end: (Long) -> Unit = { id ->
            manager.onDisconnected(id, manager.summaries.value.first { it.id == id }.connection, clean = false)
        }
        // Only the retry ends the wait.
        manager.reconnectInitialDelayMs = 60_000
        manager.connectionFactory = { id -> RecordedConnection(app, dialled) { if (it) end(id) } }

        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            lateinit var connector: ServerConnector
            activity.onActivity {
                connector = ServerConnector(app.container, it, kotlinx.coroutines.MainScope(), {}) { title, message -> error("$title: $message") }
            }
            val spec = ConnectionSpec("127.0.0.1", 1, "alice", AuthMethod.Password("old"), hostId = host.id)
            val id = manager.openSession(spec, ids.mapIndexed { i, key -> AgentKey(signer, "key$i", credentialId = key) })
            manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
            fun connected(times: Int): RecordedConnection {
                waitFor(message = "never dialled $times times") {
                    compose.waitForIdle()
                    dialled.size == times && manager.summaries.value.single().status == SessionStatus.CONNECTED
                }
                return dialled.last()
            }
            fun retry() {
                end(id)
                activity.onActivity { connector.reconnect(id) }
            }
            assertEquals(listOf("key0", "key1", "key2"), connected(1).keys)

            // One deselected, one deleted, and the port changed.
            runBlocking {
                app.container.credentialDao.delete(app.container.credentialDao.getById(ids[2])!!)
                dao.update(host.copy(port = 2, agentKeyIds = listOf(ids[0], ids[2])))
            }
            retry()
            assertEquals(2 to listOf("key0"), connected(2).run { port to keys })

            assertEquals(emptyList<String>(), dialled.last().asking)

            // Picked again: only a new connection forwards it. The other is to ask from now on.
            runBlocking {
                dao.update(host.copy(port = 2, agentKeyIds = ids.take(2)))
                app.container.credentialDao.setConfirmEachSignature(ids[0], true)
            }
            retry()
            assertEquals(listOf("key0"), connected(3).keys)
            assertEquals("Confirm Signatures was turned on since", listOf("key0"), dialled.last().asking)

            runBlocking { dao.delete(dao.getById(host.id)!!) }
            retry()
            assertEquals("a deleted server forwards nothing", 2 to emptyList<String>(), connected(4).run { port to keys })
        }
    }

    private fun storedKey(label: String) = CredentialEntity(
        type = CredentialType.PRIVATE_KEY.name, label = label, publicKeyText = null, keystoreAlias = "a",
        secretIv = byteArrayOf(1), secretCiphertext = byteArrayOf(1), passphraseIv = null, passphraseCiphertext = null, createdAt = 0,
    )
}
