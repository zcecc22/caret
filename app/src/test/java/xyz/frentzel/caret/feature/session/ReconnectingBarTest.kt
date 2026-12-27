package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ReconnectingBarTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `it says why, and offers a try only between two`() {
        var waiting by mutableStateOf(true)
        var retries = 0
        compose.setContent { CaretTheme { ReconnectingBar("Connection lost.", waiting, onRetry = { retries++ }) } }
        compose.onNodeWithText("Connection lost.").assertExists()
        compose.onNodeWithText("Retry Now").performClick()
        assertEquals(1, retries)
        waiting = false
        compose.onNodeWithText("Trying…").assertIsNotEnabled()
    }
}
