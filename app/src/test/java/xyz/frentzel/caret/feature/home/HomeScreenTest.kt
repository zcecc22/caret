package xyz.frentzel.caret.feature.home

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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
            credentialId = 1, lastConnectedAt = null, createdAt = 0),
        HostEntity(id = 2, label = "NAS", hostname = "nas.local", port = 22, username = "admin",
            credentialId = 1, lastConnectedAt = null, createdAt = 0),
    )
    private val connected = mutableListOf<String>()

    private fun show() = compose.setContent {
        CaretTheme {
            HomeScreen(
                hosts = hosts, recents = emptyList(),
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
}
