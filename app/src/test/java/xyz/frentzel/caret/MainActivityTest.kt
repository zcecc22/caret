package xyz.frentzel.caret

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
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
}
