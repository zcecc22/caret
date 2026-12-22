package xyz.frentzel.caret.ui.design

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.terminal.KeyRow
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.screenshot

/** The terminal's chrome, session rail and key row, around a stand-in screen (testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class TerminalChromeScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun search() = compose.screenshot("terminal-search") {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            xyz.frentzel.caret.feature.session.TerminalSearchBar(
                query = "error", onQueryChange = {}, matchCount = 3, matchIndex = 0,
                onNext = {}, onPrevious = {}, onClose = {},
            )
        }
    }

    @Test
    fun chrome() = compose.screenshot("terminal-chrome") {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            SessionChipRail(
                sessions = listOf(
                    SessionChipModel(1, "Production", SessionStatus.CONNECTED),
                    SessionChipModel(2, "Raspberry Pi", SessionStatus.CONNECTED, agentForwarding = true),
                    SessionChipModel(3, "Staging", SessionStatus.RECONNECTING),
                ),
                selectedId = 1, onSelect = {}, onClose = {}, onNewSession = {}, onBack = {},
                overflow = {
                    IconButton(onClick = {}) { Icon(painterResource(R.drawable.ic_sym_more_vert), "More") }
                },
            )
            MachineText(
                "deploy@prod:~\$ uptime\n 09:41:07 up 41 days, load average: 0.08\ndeploy@prod:~\$ ",
                modifier = Modifier.weight(1f).fillMaxWidth().padding(8.dp),
            )
            KeyRow(
                ctrlLatched = true, altLatched = false, onCtrlToggle = {}, onAltToggle = {},
                onSpecialKey = { _, _ -> }, onPaste = {}, keyboardVisible = true, onKeyboardToggle = {},
            )
        }
    }
}
