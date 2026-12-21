package xyz.frentzel.caret.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.BuildConfig
import xyz.frentzel.caret.ui.design.LocalReadableInset

/**
 * The Settings destination: terminal settings, trusted host keys, and About. Host key trust is per
 * host and biometric gating is per credential, so neither needs a section of its own here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenTerminalSettings: () -> Unit,
    onOpenKnownHosts: () -> Unit,
    onOpenLicenses: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    Scaffold(
        modifier = modifier,
        // MainActivity's Scaffold already applied the system bar insets without consuming them.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                windowInsets = WindowInsets(0, 0, 0, 0)
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalReadableInset.current)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSectionHeader("General", first = true)

            SettingsRow(
                title = "Terminal",
                description = "Font, cursor, scrollback, bell and key row.",
                chevron = true,
                onClick = onOpenTerminalSettings,
            )
            SettingsRow(
                title = "Trusted host keys",
                description = "The host keys accepted so far, with a fingerprint to check and a way to forget one.",
                chevron = true,
                onClick = onOpenKnownHosts,
            )

            SettingsSectionHeader("About")

            SettingsRow(
                title = "Version",
                description = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            )
            SettingsRow(
                title = "Source code",
                description = SOURCE_REPOSITORY_URL,
                onClick = { runCatching { uriHandler.openUri(SOURCE_REPOSITORY_URL) } },
            )
            SettingsRow(title = "Licences", chevron = true, onClick = onOpenLicenses)

            Spacer(modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}
