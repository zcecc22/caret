package xyz.frentzel.caret.core.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StopForwardingDialogTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `each button gives its own answer`() {
        val answers = mutableListOf<String>()
        compose.setContent {
            CaretTheme { StopForwardingDialog("deploy@nas", onKeep = { answers += "keep" }, onStop = { answers += "stop" }) }
        }
        compose.onNodeWithText("Keep Forwarding").performClick()
        compose.onNodeWithText("Stop Forwarding").performClick()
        assertEquals(listOf("keep", "stop"), answers)
    }
}
