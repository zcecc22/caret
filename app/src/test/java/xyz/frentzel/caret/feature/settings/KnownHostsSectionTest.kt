package xyz.frentzel.caret.feature.settings

import android.app.Application
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import java.security.KeyPairGenerator
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.waitFor
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KnownHostsSectionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `forgetting a Host Key that is already gone says so`() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
        val file = folder.newFile("known_hosts").apply { writeText("nas.local ${SshPublicKey.of(key).line()}\n") }
        compose.setContent { CaretTheme { KnownHostsSection(file) } }
        fun shown(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        waitFor(message = "never listed") { compose.waitForIdle(); shown("nas.local") }
        file.writeText("")
        compose.onNodeWithContentDescription("Forget the Host Key for nas.local").performClick()
        compose.onNodeWithText("Forget").performClick()
        waitFor(message = "still listed") { compose.waitForIdle(); !shown("nas.local") }
        compose.waitForIdle()
        compose.onNodeWithText("That entry is already gone.").assertExists()
    }

    /** A name as long as the row must not take the button's place. */
    @Test
    fun `a Host Key with a long name can still be forgotten`() {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
        val host = "buildrunner0123456789abcdef0123456789abcdef0123456789abcdef.lan"
        val file = folder.newFile("known_hosts").apply { writeText("$host ${SshPublicKey.of(key).line()}\n") }
        compose.setContent { CaretTheme { KnownHostsSection(file) } }
        waitFor(message = "never listed") { compose.waitForIdle(); compose.onAllNodesWithText(host).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Forget the Host Key for $host").assertWidthIsAtLeast(40.dp)
    }
}
