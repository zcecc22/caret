package xyz.frentzel.caret.feature.settings

import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import xyz.frentzel.caret.testing.openedScreenshot
import androidx.compose.ui.test.onNodeWithText
import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.screenshot

/** The settings screens, for design review (see testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SettingsScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val dir = TemporaryFolder()

    @Test
    fun settings() = compose.screenshot("settings") {
        SettingsScreen(onBack = {}, onOpenTerminalSettings = {}, onOpenKnownHosts = {}, onOpenLicenses = {})
    }

    @Test
    fun terminal() = compose.screenshot("settings-terminal") { TerminalSettingsScreen(onBack = {}) }

    @Test
    fun knownHosts() {
        // Throwaway public keys, made for this picture.
        val file = dir.newFile("known_hosts").apply {
            writeText(
                "prod.example.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI\n" +
                    "[nas.local]:2222 ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBIqClmMw4wuBic6i/B00jHq/5Bis3SwcjSMBNgjLmc471uvF+qHuzM3YtyokU11S7da6P74Yu9KxcyZBPceeRRo=\n",
            )
        }
        compose.screenshot("settings-known-hosts") { KnownHostsScreen(knownHostsFile = file, onBack = {}) }
    }

    @Test
    fun licences() = compose.screenshot("settings-licences") { LicenseScreen(onBack = {}) }

    @Test
    fun knownHostsEmpty() {
        val file = dir.newFile("known_hosts_empty")
        compose.screenshot("settings-known-hosts-empty") { KnownHostsScreen(knownHostsFile = file, onBack = {}) }
    }

    @Test
    fun terminalLower() = compose.screenshot("settings-terminal-lower", beforeCapture = {
        // To the end: scrolling Bell into view alone moved the page a few pixels.
        compose.onRoot().performTouchInput { swipeUp(durationMillis = 300) }
    }) { TerminalSettingsScreen(onBack = {}) }

    @Test
    fun fontMenu() = compose.openedScreenshot("settings-font-menu", popup = true, act = {
        onNodeWithText("Font family").performClick()
    }) { TerminalSettingsScreen(onBack = {}) }

    @Test
    fun forgetHost() {
        val file = dir.newFile("known_hosts").apply {
            writeText("prod.example.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI\n")
        }
        compose.openedScreenshot("dialog-forget-host-key", act = {
            onNodeWithContentDescription("Forget this key").performClick()
        }) { KnownHostsScreen(knownHostsFile = file, onBack = {}) }
    }
}
