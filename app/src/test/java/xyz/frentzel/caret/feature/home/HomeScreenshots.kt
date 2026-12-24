package xyz.frentzel.caret.feature.home

import android.app.Application
import android.os.SystemClock
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SessionSummary
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.SampleData
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.openedScreenshot
import xyz.frentzel.caret.testing.screenshot
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** Home in its main states, for design review (see testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HomeScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val hosts = SampleData.hosts

    @Test
    fun empty() = compose.screenshot("home-empty") {
        HomeScreen(
            hosts = emptyList(), recents = emptyList(),
            onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    @Test
    fun servers() = compose.screenshot("home-servers") {
        HomeScreen(
            hosts = hosts, recents = emptyList(),
            onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    @Test
    fun serversWithSessions() {
        val sessions = listOf(
            liveSession(1, "deploy@prod.example.com", hostId = 1, "deploy@prod:~\$ uptime\n 09:41:07 up 41 days,  load average: 0.08, 0.11, 0.09\ndeploy@prod:~\$ "),
            liveSession(2, "pi@pi.local", hostId = 5, "pi@raspberrypi:~ \$ vcgencmd measure_temp\ntemp=47.2'C\npi@raspberrypi:~ \$ "),
        )
        compose.screenshot("home-sessions") {
            HomeScreen(
                hosts = hosts, recents = emptyList(), liveSessions = sessions,
                onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
            )
        }
    }

    /** A real session against the test server, its screen filled with [output]. */
    private fun liveSession(id: Long, label: String, hostId: Long, output: String): SessionSummary = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val connection = SshConnection(CoroutineScope(SupervisorJob() + Dispatchers.Default), app, testBackend, {}, {})
        server.passwords["alice"] = "hunter2"
        val gate = HostVerificationGate()
        HostKeyAnswerer(gate)
        connection.connect(
            "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
            verifierIn(dir.root, gate), cols = 60, rows = 12,
        )
        val shell = server.awaitShell(server.shells.size - 1)
        shell.send("\u001b[2J\u001b[H" + output.replace("\n", "\r\n"))
        val marker = output.lines().first()
        waitFor(message = "output never reached the emulator") {
            runBlocking(Dispatchers.Main) { connection.emulator.screen.transcriptText.contains(marker) }
        }
        SessionSummary(
            id = id, label = label, status = SessionStatus.CONNECTED, error = null, connection = connection,
            connectedAtElapsedRealtime = SystemClock.elapsedRealtime() - 3_725_000, hostId = hostId,
        )
    }

    private val homeScreen: @androidx.compose.runtime.Composable () -> Unit = {
        HomeScreen(
            hosts = hosts, recents = emptyList(),
            onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    @Test
    fun hostMenu() = compose.openedScreenshot("home-host-menu", popup = true, act = {
        onNodeWithText("Staging").performTouchInput { longClick() }
    }, content = homeScreen)

    @Test
    fun deleteHost() = compose.openedScreenshot("dialog-delete-host", act = {
        onNodeWithText("Staging").performTouchInput { longClick() }
        onNodeWithText("Delete").performClick()
    }, content = homeScreen)

    @Test
    fun sessionMenu() {
        val sessions = listOf(liveSession(1, "deploy@prod.example.com", hostId = 1, "deploy@prod:~\$ uptime\n 09:41:07 up 41 days\ndeploy@prod:~\$ "))
        compose.openedScreenshot("home-session-menu", popup = true, act = {
            onAllNodesWithText("Production")[0].performTouchInput { longClick() }
        }) {
            HomeScreen(
                hosts = hosts, recents = emptyList(), liveSessions = sessions,
                onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
            )
        }
    }
}
