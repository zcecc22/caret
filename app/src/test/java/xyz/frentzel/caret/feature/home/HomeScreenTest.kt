package xyz.frentzel.caret.feature.home

import xyz.frentzel.caret.testing.testBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.robolectric.RuntimeEnvironment
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SessionSummary
import xyz.frentzel.caret.ssh.SshConnection
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val hosts = listOf(
        HostEntity(id = 1, label = "Production", hostname = "prod.example.com", port = 22, username = "deploy",
            credentialId = 1, createdAt = 0),
        HostEntity(id = 2, label = "NAS", hostname = "nas.local", port = 22, username = "admin",
            credentialId = 1, createdAt = 0),
    )
    private val connected = mutableListOf<String>()

    private fun show() = compose.setContent {
        CaretTheme {
            HomeScreen(
                hosts = hosts,
                onConnectSaved = { connected += it.hostname },
                onAddHost = {}, onEditHost = {}, onDeleteHost = {},
            )
        }
    }

    @Test
    fun `tapping a server tile connects to it`() {
        show()
        compose.onNodeWithText("NAS").performClick()
        assertEquals(listOf("nas.local"), connected)
    }

    @Test
    fun `servers are alphabetical, with no search field or sort control`() {
        show()
        val nas = compose.onNodeWithText("NAS").fetchSemanticsNode().boundsInRoot
        val prod = compose.onNodeWithText("Production").fetchSemanticsNode().boundsInRoot
        assertTrue("NAS comes before Production", nas.top < prod.top || (nas.top == prod.top && nas.left < prod.left))
        compose.onNodeWithContentDescription("Search or user@host").assertDoesNotExist()
        compose.onNodeWithContentDescription("Sort servers").assertDoesNotExist()
    }

    @Test
    fun `a server's tile opens its live Session, not one that ended before it`() {
        val opened = mutableListOf<Long>()
        val connection = SshConnection(CoroutineScope(SupervisorJob()), RuntimeEnvironment.getApplication(), testBackend)
        fun session(id: Long, status: SessionStatus) = SessionSummary(
            id = id, label = "admin@nas.local:22", status = status, error = null, connection = connection,
            connectedAtElapsedRealtime = null, hostId = 2,
        )
        compose.setContent {
            CaretTheme {
                HomeScreen(
                    hosts = hosts,
                    liveSessions = listOf(session(1, SessionStatus.DISCONNECTED), session(2, SessionStatus.CONNECTED)),
                    onConnectSaved = {}, onOpenSession = { opened += it },
                    onAddHost = {}, onEditHost = {}, onDeleteHost = {},
                )
            }
        }
        compose.onNodeWithText("admin@nas.local").performClick()
        assertEquals(listOf(2L), opened)
    }

    @Test
    fun `a server moved to another address isn't taken for its Session at the old one`() {
        val connection = SshConnection(CoroutineScope(SupervisorJob()), RuntimeEnvironment.getApplication(), testBackend)
        val old = SessionSummary(
            id = 1, label = "admin@old.local:22", status = SessionStatus.CONNECTED, error = null, connection = connection,
            connectedAtElapsedRealtime = null, hostId = 2,
        )
        compose.setContent {
            CaretTheme {
                HomeScreen(
                    hosts = hosts, liveSessions = listOf(old),
                    onConnectSaved = { connected += it.hostname }, onOpenSession = { error("opened the old address") },
                    onAddHost = {}, onEditHost = {}, onDeleteHost = {},
                )
            }
        }
        compose.onNodeWithText("admin@nas.local").performClick()
        assertEquals(listOf("nas.local"), connected)
    }
}
