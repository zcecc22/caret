package xyz.frentzel.caret.feature.settings

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import xyz.frentzel.caret.testing.openedScreenshot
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

    // Throwaway public keys, made for these pictures.
    private fun knownHostsFile() = dir.newFile("known_hosts").apply {
        writeText(
            "prod.example.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI\n" +
                "[nas.local]:2222 ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBIqClmMw4wuBic6i/B00jHq/5Bis3SwcjSMBNgjLmc471uvF+qHuzM3YtyokU11S7da6P74Yu9KxcyZBPceeRRo=\n",
        )
    }

    /** The one Settings page, scrolled until [text] is in view. */
    private fun at(name: String, text: String?, file: java.io.File = knownHostsFile()) =
        compose.screenshot(name, beforeCapture = {
            if (text != null) {
                // Down to the end first, then back up: scrolling a node into view from below
                // leaves it at the top edge, from above at the bottom one.
                compose.onNodeWithText("Licences").performScrollTo()
                compose.onNodeWithText(text).performScrollTo()
            }
        }) { SettingsScreen(onBack = {}, knownHostsFile = file) }

    @Test
    fun settings() = at("settings", null)

    @Test
    fun keyRowAndBell() = at("settings-key-row-bell", "KEY ROW")

    @Test
    fun knownHosts() = at("settings-known-hosts", "TRUSTED HOST KEYS")

    @Test
    fun knownHostsEmpty() = at("settings-known-hosts-empty", "TRUSTED HOST KEYS", dir.newFile("empty"))

    @Test
    fun about() = at("settings-about", "ABOUT")

    @Test
    fun fontMenu() = compose.openedScreenshot("settings-font-menu", popup = true, act = {
        onNodeWithText("Font family").performClick()
    }) { SettingsScreen(onBack = {}, knownHostsFile = knownHostsFile()) }

    @Test
    fun forgetHost() = compose.openedScreenshot("dialog-forget-host-key", act = {
        onNodeWithText("prod.example.com").performScrollTo()
        onAllNodesWithContentDescription("Forget the Host Key", substring = true)[0].performClick()
    }) { SettingsScreen(onBack = {}, knownHostsFile = knownHostsFile()) }
}
