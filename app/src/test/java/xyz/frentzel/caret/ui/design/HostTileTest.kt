package xyz.frentzel.caret.ui.design

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.testing.PHONE

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HostTileTest {
    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<String>()

    private fun tile() = compose.setContent {
        CaretTheme {
            HostTile(
                displayName = "Production", identity = "deploy@prod.example.com", liveStatus = null,
                onClick = { events += "connect" }, onEdit = { events += "edit" },
                onDuplicate = { events += "duplicate" }, onDelete = { events += "delete" },
            )
        }
    }

    @Test
    fun `a tap connects`() {
        tile()
        compose.onNodeWithText("Production").performClick()
        assertEquals(listOf("connect"), events)
    }

    @Test
    fun `long-press opens the menu, and there is no per-tile overflow button`() {
        tile()
        compose.onAllNodesWithContentDescription("More options for Production").assertCountEquals(0)
        compose.onNodeWithText("Production").performTouchInput { longClick() }
        compose.onNodeWithText("Edit").performClick()
        assertEquals(listOf("edit"), events)
    }
}
