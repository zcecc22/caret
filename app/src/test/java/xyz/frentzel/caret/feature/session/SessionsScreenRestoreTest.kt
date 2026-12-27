package xyz.frentzel.caret.feature.session

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.ssh.AgentKey
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.ProxyHop
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.testing.NoopSessionAlerts
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SessionsScreenRestoreTest {
    @get:Rule
    val compose = createComposeRule()

    private val context get() = RuntimeEnvironment.getApplication()
    private val manager by lazy {
        SessionManager(context, HostVerificationGate(), KeyboardInteractiveGate(), NoopSessionAlerts(context), testBackend)
    }

    @After
    fun tearDown() = manager.disconnectAll()

    private fun open(name: String) =
        manager.openSession(ConnectionSpec(name, 1, "alice", AuthMethod.Password("x"), hostId = null))

    @Test
    fun `a rotation stays on the Session switched to, not the one the screen opened with`() {
        val first = open("alpha.invalid")
        val second = open("beta.invalid")
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            CaretTheme { SessionsScreen(sessionManager = manager, onNewSession = {}, onReconnect = {}, initialSessionId = first) }
        }
        compose.waitForIdle()
        assertEquals(first, manager.shownSessionId)
        compose.onNodeWithContentDescription("2 Sessions", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("beta.invalid").performClick()
        compose.waitForIdle()
        assertEquals(second, manager.shownSessionId)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(second, manager.shownSessionId)
    }

    /** The bar used to lie over the search field, which could then neither be read nor closed. */
    @Test
    fun `the reconnecting bar leaves Scrollback search free`() {
        manager.connectionFactory = { NeverConnects(context) }
        val id = open("alpha.invalid")
        compose.setContent { CaretTheme { SessionsScreen(sessionManager = manager, onNewSession = {}, onReconnect = {}) } }
        compose.waitForIdle()
        manager.beginConnectIfNeeded(id, 80, 24, 8, 16)
        compose.runOnUiThread { manager.onDisconnected(id, manager.summaries.value.single().connection, clean = false) }
        compose.waitForIdle()
        compose.onNodeWithText("Reconnecting").assertExists()
        compose.onNodeWithContentDescription("alpha.invalid, ", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Search").performClick()
        compose.waitForIdle()
        val field = compose.onNodeWithContentDescription("Search Scrollback").getUnclippedBoundsInRoot()
        val bar = compose.onNodeWithText("Reconnecting").getUnclippedBoundsInRoot()
        assertTrue("the bar at ${bar.top} covers the field, down to ${field.bottom}", bar.top >= field.bottom)
    }
}

private class NeverConnects(context: Context) :
    SshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), context, testBackend, {}) {
    override suspend fun connect(
        host: String, port: Int, username: String, authMethod: AuthMethod, hostKeyVerifier: HostKeyCheck, cols: Int, rows: Int,
        cellWidthPx: Int, cellHeightPx: Int, hops: List<ProxyHop>, agentKeys: List<AgentKey>, policy: CryptoPolicy,
    ) = awaitCancellation()
}
