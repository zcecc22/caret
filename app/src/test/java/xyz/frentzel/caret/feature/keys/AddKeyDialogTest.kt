package xyz.frentzel.caret.feature.keys

import android.app.Application
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddKeyDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `an import's error goes once another Key is entered`() {
        val failure = IllegalStateException("refused for the test")
        compose.setContent {
            AddKeyDialog("Import", "Import Key", onDismiss = {}, onConfirm = { _, _, _, _, _, _ -> failure }, importing = true)
        }
        val field = compose.onNode(hasText("Or paste Private Key") and hasSetTextAction())
        field.performTextReplacement("first")
        compose.onNodeWithText("Import Key").performClick()
        val message = keyImportErrorMessage(failure)
        compose.onNodeWithText(message).assertExists()

        field.performTextReplacement("second")
        compose.onNodeWithText(message).assertDoesNotExist()
    }
}
