package xyz.frentzel.caret.feature.session

import androidx.compose.ui.test.onNodeWithContentDescription
import xyz.frentzel.caret.ssh.HopTrace
import xyz.frentzel.caret.ssh.StepState
import xyz.frentzel.caret.ssh.ConnectStep
import xyz.frentzel.caret.ssh.ConnectTrace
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
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class FailedSessionCardTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `shows the reason, and Retry and Close do what they say`() {
        val events = mutableListOf<String>()
        compose.setContent {
            CaretTheme {
                FailedSessionCard(error = "Connection refused", onRetry = { events += "retry" }, onClose = { events += "close" })
            }
        }
        compose.onNodeWithText("Connection refused").assertExists()
        compose.onNodeWithText("Retry").performClick()
        compose.onNodeWithText("Close session").performClick()
        assertEquals(listOf("retry", "close"), events)
    }

    @Test
    fun `the checklist shows every step, the failed one with the reason`() {
        val steps = linkedMapOf(
            ConnectStep.REACH to StepState.DONE,
            ConnectStep.SECURE_CHANNEL to StepState.DONE,
            ConnectStep.HOST_KEY to StepState.DONE,
            ConnectStep.SIGN_IN to StepState.FAILED,
            ConnectStep.SHELL to StepState.NOT_REACHED,
        )
        val trace = ConnectTrace(
            listOf(
                HopTrace("bastion", "bastion.example.com:22", isTarget = false, steps = steps.filterKeys { it != ConnectStep.SHELL }.mapValues { StepState.DONE }),
                HopTrace("prod", "prod.example.com:22", isTarget = true, steps = steps),
            ),
        )
        compose.setContent {
            CaretTheme { FailedSessionCard(error = "Authentication failed", onRetry = {}, onClose = {}, trace = trace) }
        }
        compose.onNodeWithContentDescription("Jump Host, bastion.example.com:22, done").assertExists()
        compose.onNodeWithContentDescription("Reach server, prod.example.com:22, done").assertExists()
        compose.onNodeWithContentDescription("Secure channel, done").assertExists()
        compose.onNodeWithContentDescription("Host Key, done").assertExists()
        compose.onNodeWithContentDescription("Sign in, failed").assertExists()
        compose.onNodeWithContentDescription("Open Shell, not reached").assertExists()
        compose.onNodeWithText("Authentication failed").assertExists()
    }
}
