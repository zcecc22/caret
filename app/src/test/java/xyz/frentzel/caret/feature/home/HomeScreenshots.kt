package xyz.frentzel.caret.feature.home

import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithText
import xyz.frentzel.caret.testing.openedScreenshot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import android.app.Application
import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.createComposeRule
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
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SessionSummary
import xyz.frentzel.caret.ssh.SshConnection
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.screenshot
import xyz.frentzel.caret.testing.testBackend
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor
import xyz.frentzel.caret.ui.design.Selenized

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

    private val work = Group(1, "Work", Selenized.blue)
    private val home = Group(2, "Home lab", Selenized.green)
    private val groups = listOf(work.entity, home.entity)
    private val hosts = listOf(
        host(1, "Production", "prod.example.com", "deploy", group = work),
        host(2, "Staging", "staging.example.com", "deploy", group = work, port = 2222),
        host(3, "CI runner", "ci-01.example.com", "build", group = work, color = Selenized.violet),
        host(4, "NAS", "nas.local", "admin", group = home),
        host(5, "Raspberry Pi", "pi.local", "pi", group = home, color = Selenized.magenta),
        host(6, null, "router.lan", "root", group = home),
        host(7, "VPS", "203.0.113.7", "root"),
    )

    @Test
    fun empty() = compose.screenshot("home-empty") {
        HomeScreen(
            hosts = emptyList(), recents = emptyList(),
            onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    @Test
    fun servers() = compose.screenshot("home-servers") {
        HomeScreen(
            hosts = hosts, recents = emptyList(), groups = groups,
            onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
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
                hosts = hosts, recents = emptyList(), groups = groups, liveSessions = sessions,
                onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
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

    private class Group(id: Long, name: String, color: androidx.compose.ui.graphics.Color) {
        val entity = GroupEntity(id = id, name = name, color = color.toArgb())
    }

    private fun host(
        id: Long, label: String?, hostname: String, user: String,
        group: Group? = null, port: Int = 22, color: androidx.compose.ui.graphics.Color? = null,
    ) = HostEntity(
        id = id, label = label, hostname = hostname, port = port, username = user, credentialId = 1,
        lastConnectedAt = null, createdAt = 0, groupId = group?.entity?.id, color = color?.toArgb(),
    )

    @Test
    fun searching() = compose.screenshot("home-search", beforeCapture = {
        compose.onNodeWithContentDescription("Search or user@host").performTextInput("ops@db.example.com")
    }) {
        HomeScreen(
            hosts = hosts, recents = emptyList(), groups = groups,
            onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    @Test
    fun collapsedGroup() = compose.screenshot("home-collapsed-group") {
        HomeScreen(
            hosts = hosts, recents = emptyList(), groups = listOf(work.entity.copy(collapsed = true), home.entity),
            onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    private val homeScreen: @androidx.compose.runtime.Composable () -> Unit = {
        HomeScreen(
            hosts = hosts, recents = emptyList(), groups = groups,
            onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
        )
    }

    @Test
    fun sortMenu() = compose.openedScreenshot("home-sort-menu", popup = true, act = {
        onNodeWithContentDescription("Sort servers").performClick()
    }, content = homeScreen)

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
    fun groupMenu() = compose.openedScreenshot("home-group-menu", popup = true, act = {
        onNodeWithContentDescription("More options for Work").performClick()
    }, content = homeScreen)

    @Test
    fun editGroup() = compose.openedScreenshot("dialog-edit-group", act = {
        onNodeWithContentDescription("More options for Work").performClick()
        onNodeWithText("Edit").performClick()
    }, content = homeScreen)

    @Test
    fun deleteGroup() = compose.openedScreenshot("dialog-delete-group", act = {
        onNodeWithContentDescription("More options for Work").performClick()
        onNodeWithText("Delete").performClick()
    }, content = homeScreen)

    @Test
    fun sessionMenu() {
        val sessions = listOf(liveSession(1, "deploy@prod.example.com", hostId = 1, "deploy@prod:~\$ uptime\n 09:41:07 up 41 days\ndeploy@prod:~\$ "))
        compose.openedScreenshot("home-session-menu", popup = true, act = {
            onAllNodesWithText("Production")[0].performTouchInput { longClick() }
        }) {
            HomeScreen(
                hosts = hosts, recents = emptyList(), groups = groups, liveSessions = sessions,
                onQuickConnect = {}, onConnectSaved = {}, onAddHost = {}, onEditHost = {}, onDeleteHost = {},
            )
        }
    }
}
