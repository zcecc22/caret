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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import xyz.frentzel.caret.R
import xyz.frentzel.caret.BuildConfig
import xyz.frentzel.caret.ui.design.LocalReadableInset
import java.io.File

/**
 * Settings, all on one page: the terminal (Font, Cursor, Scrollback, Key Row, Bell), the trusted
 * Host Keys, the version, and the licences (whose GPL card links the source). Host Key trust is per host and Biometric Unlock is per
 * Credential, so neither needs more here.
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    knownHostsFile: File,
    modifier: Modifier = Modifier,
) {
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
            TerminalSettingsSections()
            KnownHostsSection(knownHostsFile)
            GroupedSection(label = "About") {
                GroupedRow(
                    title = "Version",
                    supporting = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    supportingIsMachineText = true,
                )
            }
            LicenceSections()
        }
    }
}
