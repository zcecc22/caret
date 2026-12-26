package xyz.frentzel.caret.core.ui

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.KeyboardInteractivePrompt
import xyz.frentzel.caret.testing.waitFor
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardInteractiveDialogTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `Cancel gives up the login, not only the first of its questions`() {
        val gate = KeyboardInteractiveGate()
        val prompter = gate.newPrompter()
        compose.setContent {
            val pending by gate.pending.collectAsState()
            CaretTheme { pending.values.firstOrNull()?.let { KeyboardInteractiveDialog(it) } }
        }
        val answers = CompletableFuture.supplyAsync {
            listOf("Password: ", "Code: ").map { prompter.respond("", "", it, false) }
        }
        waitFor(message = "no question") { compose.waitForIdle(); gate.pending.value.isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("", ""), answers.get(5, TimeUnit.SECONDS))
    }

    /** The server words the question, and some send a page of terms with it. */
    @Test
    fun `a long notice from the server leaves the answer in reach`() {
        val prompt = KeyboardInteractivePrompt(
            sessionLabel = "deploy@nas", name = "Notice", instruction = "Authorised use only.\n".repeat(80),
            prompt = "Verification code: ", echo = false, respond = {},
        )
        compose.setContent { CaretTheme { KeyboardInteractiveDialog(prompt) } }
        compose.onNode(hasSetTextAction()).performScrollTo().assertIsDisplayed()
    }
}
