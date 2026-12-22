package xyz.frentzel.caret.feature.settings

import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.GroupedRow
import xyz.frentzel.caret.ui.design.ScreenScaffold
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import xyz.frentzel.caret.R
import xyz.frentzel.caret.BuildConfig
import xyz.frentzel.caret.ui.design.LocalReadableInset

/**
 * The Settings destination: terminal settings, trusted host keys, and About. Host key trust is per
 * host and biometric gating is per credential, so neither needs a section of its own here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenTerminalSettings: () -> Unit,
    onOpenKnownHosts: () -> Unit,
    onOpenLicenses: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    ScreenScaffold(title = "Settings", onBack = onBack, modifier = modifier) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalReadableInset.current)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            GroupedSection(label = "General") {
                GroupedRow(
                    title = "Terminal",
                    supporting = "Font, cursor, scrollback, bell and key row.",
                    trailing = { Chevron() },
                    onClick = onOpenTerminalSettings,
                )
                GroupedRow(
                    title = "Trusted host keys",
                    supporting = "The host keys accepted so far, with a fingerprint to check and a way to forget one.",
                    trailing = { Chevron() },
                    onClick = onOpenKnownHosts,
                )
            }
            GroupedSection(label = "About") {
                GroupedRow(
                    title = "Version",
                    supporting = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    supportingIsMachineText = true,
                )
                GroupedRow(
                    title = "Source code",
                    supporting = SOURCE_REPOSITORY_URL,
                    supportingIsMachineText = true,
                    onClick = { runCatching { uriHandler.openUri(SOURCE_REPOSITORY_URL) } },
                )
                GroupedRow(title = "Licences", trailing = { Chevron() }, onClick = onOpenLicenses)
            }
        }
    }
}
