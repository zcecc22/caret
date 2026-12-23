package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SessionSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val sessions = listOf(
        SessionItem(1, "Production", SessionStatus.CONNECTED),
        SessionItem(2, "Raspberry Pi", SessionStatus.FAILED),
    )
    private val events = mutableListOf<String>()

    private var open by mutableStateOf(true)
    private var logging by mutableStateOf(false)
    private var loggable by mutableStateOf(true)
    private var started = false

    /** Shows the sheet; the content is set once, later calls reopen it. */
    private fun sheet(isLogging: Boolean = false, canLog: Boolean = true) {
        logging = isLogging
        loggable = canLog
        open = true
        if (started) return compose.waitForIdle()
        started = true
        compose.setContent {
            var bell by remember { mutableStateOf(BellMode.entries.first()) }
            CaretTheme {
                SessionPill(current = sessions[0], count = sessions.size, onClick = { open = true })
                if (open) {
                    SessionSheet(
                        sessions = sessions, selectedId = 1,
                        onSelect = { events += "select $it" }, onCloseSession = { events += "close $it" },
                        onNewSession = { events += "new" }, onSearch = { events += "search" },
                        bellMode = bell, onBellMode = { bell = it; events += "bell ${it.name}" },
                        isLogging = logging, canLog = loggable,
                        onStartLogging = { events += "log" }, onStopLogging = { events += "stop" },
                        onDismiss = { open = false; events += "dismiss" },
                    )
                }
            }
        }
    }

    @Test
    fun `the pill says which session, its state and how many are open`() {
        sheet()
        compose.onNodeWithContentDescription("Production, live, 2 sessions").performClick()
    }

    @Test
    fun `tapping a session switches to it and closes the sheet`() {
        sheet()
        compose.onNodeWithText("Raspberry Pi").performClick()
        assertEquals(listOf("dismiss", "select 2"), events)
    }

    @Test
    fun `x closes that session and leaves the sheet open`() {
        sheet()
        compose.onNodeWithContentDescription("Close Raspberry Pi").performClick()
        assertEquals(listOf("close 2"), events)
    }

    @Test
    fun `new session, search and close session act on the selected session`() {
        sheet()
        compose.onNodeWithText("New session").performClick()
        sheet()
        compose.onNodeWithText("Search").performClick()
        sheet()
        compose.onNodeWithText("Close session").performClick()
        assertEquals(listOf("dismiss", "new", "dismiss", "search", "dismiss", "close 1"), events)
    }

    @Test
    fun `bell cycles through the modes in place`() {
        sheet()
        compose.onNodeWithText("Bell").performClick()
        assertEquals(listOf("bell ${BellMode.entries[1].name}"), events)
    }

    @Test
    fun `logging shows Stop while logging, and Log only when it can`() {
        sheet(isLogging = true)
        compose.onNodeWithText("Stop logging").performClick()
        assertEquals(listOf("dismiss", "stop"), events)
        sheet(isLogging = false, canLog = false)
        compose.onAllNodesWithText("Log session to file…").assertCountEquals(0)
    }
}
