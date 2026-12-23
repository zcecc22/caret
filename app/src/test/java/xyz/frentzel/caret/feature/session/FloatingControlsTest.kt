package xyz.frentzel.caret.feature.session

import android.app.Application
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.Dp
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.prefs.SessionLayoutPreferences
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.EmptyHostDao
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.ui.design.CaretTheme

/** With a Physical Keyboard hiding the Key Row, the floating pill and toggle sit below the grid, not over it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FloatingControlsTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val main = MainDispatcherRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val manager by lazy {
        SessionManager(context, EmptyHostDao(), HostVerificationGate(), KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
    }

    @After
    fun tearDown() = manager.disconnectAll()

    @Test
    fun `the floating keyboard toggle is below the terminal, not over its last rows`() {
        SessionLayoutPreferences.setHideKeyBarWithKeyboard(context, true)
        // Nobody listens on this port: the session fails at once, which is enough for the layout.
        val closed = java.net.ServerSocket(0).use { it.localPort }
        val id = manager.openSession(ConnectionSpec("127.0.0.1", closed, "alice", AuthMethod.Password("x"), hostId = 1))
        val host = HostEntity(id = 1, label = "Production", hostname = "127.0.0.1", port = 22, username = "alice", credentialId = 1, lastConnectedAt = null, createdAt = 0)
        compose.setContent {
            val attached = Configuration(LocalConfiguration.current).apply {
                keyboard = Configuration.KEYBOARD_QWERTY
                hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO
            }
            CompositionLocalProvider(LocalConfiguration provides attached) {
                CaretTheme { SessionsScreen(sessionManager = manager, onNewSession = {}, hosts = listOf(host), initialSessionId = id) }
            }
        }
        compose.waitForIdle()
        val terminal = compose.onNodeWithContentDescription("Terminal, ", substring = true, useUnmergedTree = true).getBoundsInRoot()
        val toggle = compose.onNodeWithContentDescription("the keyboard", substring = true, useUnmergedTree = true).getBoundsInRoot()
        assertTrue("toggle top ${toggle.top} should be at or below the terminal's bottom ${terminal.bottom}", toggle.top >= terminal.bottom - Dp(0.5f))
    }
}
