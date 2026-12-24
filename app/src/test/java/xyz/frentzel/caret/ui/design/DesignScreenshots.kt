package xyz.frentzel.caret.ui.design

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.Modifier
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
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.screenshot

/** The design system's pieces on one screen, for review (see testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class DesignScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun components() = compose.screenshot("components") {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState()),
        ) {
            LargeTitleBar("Servers", TopAppBarDefaults.exitUntilCollapsedScrollBehavior())
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                PillSearchField("", {}, "Search or user@host")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HostBadge("Home Server", Selenized.cyan)
                    HostBadge("db-01.example", Selenized.magenta)
                    HostBadge("router", Selenized.orange)
                    HostBadge("pi", null)
                }
                GroupedSection(label = "Terminal", footer = "Applies to new sessions.") {
                    GroupedRow("Font size", trailing = { Text("13 sp", color = MaterialTheme.colorScheme.onSurfaceVariant) }, onClick = {})
                    GroupedRow("Cursor blink", trailing = { Switch(true, {}) })
                    GroupedRow("Scrollback", supporting = "Lines kept above the screen", onClick = {})
                }
                GroupedSection(label = "Security") {
                    GroupedRow("Known hosts", supporting = "SHA256:k3Gx8nQ2…", supportingIsMachineText = true, onClick = {})
                    GroupedRow("Delete all data", titleColor = MaterialTheme.colorScheme.error, onClick = {})
                }
            }
        }
    }
}
