package xyz.frentzel.caret.feature.session

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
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
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SessionSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var sessions by mutableStateOf(listOf(
        SessionItem(
            1, "Production", SessionStatus.CONNECTED,
            agentForwarding = true,
            negotiated = Negotiated.of("mlkem768x25519-sha256", "ssh-ed25519", "chacha20-poly1305@openssh.com", "hmac-sha2-256-etm@openssh.com"),
        ),
        SessionItem(2, "Raspberry Pi", SessionStatus.FAILED),
    ))
    private val events = mutableListOf<String>()

    private var open by mutableStateOf(true)
    private var choosing by mutableStateOf(false)
    private var started = false

    /** Shows the sheet; the content is set once, later calls reopen it. */
    private fun sheet() {
        open = true
        if (started) return compose.waitForIdle()
        started = true
        compose.setContent {
            CaretTheme {
                SessionKey(current = sessions[0], count = sessions.size, onClick = { open = true })
                if (open) {
                    SessionSheet(
                        sessions = sessions, selectedId = 1,
                        onSelect = { events += "select $it" }, onCloseSession = { events += "close $it" },
                        onServers = { events += "servers" },
                        onStopForwarding = { events += "stop $it" }, onSignatures = { events += "signatures ${it.name}" },
                        onDismiss = { open = false; events += "dismiss" },
                        choosing = choosing,
                    )
                }
            }
        }
    }

    @Test
    fun `the session key says which session, its state and how many are open`() {
        sheet()
        compose.onNodeWithContentDescription("Production, live, 2 Sessions").performClick()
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
    fun `Servers leaves the sheet, and closing the Session leaves the sheet to the screen`() {
        sheet()
        compose.onNodeWithText("Servers").performClick()
        sheet()
        compose.onNodeWithText("Close Session").performClick()
        assertEquals(listOf("dismiss", "servers", "close 1"), events)
    }

    @Test
    fun `choosing where to go next offers the Sessions and Servers, and nothing about this one`() {
        choosing = true
        sheet()
        compose.onNodeWithText("Production").assertExists()
        compose.onNodeWithText("Raspberry Pi").assertExists()
        compose.onNodeWithText("Servers").assertExists()
        compose.onNodeWithText("Close Session").assertDoesNotExist()
        compose.onNodeWithText("Signature History").assertDoesNotExist()
    }

    @Test
    fun `forwarding stops with one tap and the sheet stays, and is only offered while it is on`() {
        sheet()
        compose.onNodeWithText("Stop Agent Forwarding").performClick()
        assertEquals(listOf("stop 1"), events)
        compose.onNodeWithText("Signature History").performClick()
        assertEquals(listOf("stop 1", "dismiss", "signatures Production"), events)
        sessions = sessions.map { it.copy(agentForwarding = false) }
        sheet()
        compose.onNodeWithText("Stop Agent Forwarding").assertDoesNotExist()
    }

    @Test
    fun `the selected session shows what it negotiated, short, and that it is quantum-safe`() {
        sheet()
        compose.onNodeWithText("mlkem768x25519 · chacha20-poly1305 · ssh-ed25519").assertExists()
        compose.onNodeWithText("Connection").assertExists()
        compose.onNode(hasStateDescription("Quantum-safe")).assertExists()
    }

    @Test
    fun `short names keep a MAC only where the cipher needs one`() {
        assertEquals(
            "curve25519 · aes256-ctr · hmac-sha2-512 · rsa-sha2-512",
            connectionSummary(Negotiated.of("curve25519-sha256@libssh.org", "rsa-sha2-512", "aes256-ctr", "hmac-sha2-512-etm@openssh.com")),
        )
        assertEquals(
            "sntrup761x25519 · aes256-gcm · ecdsa-sha2-nistp256",
            connectionSummary(Negotiated.of("sntrup761x25519-sha512@openssh.com", "ecdsa-sha2-nistp256", "aes256-gcm@openssh.com", "hmac-sha2-256")),
        )
    }

}
