package xyz.frentzel.caret.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.ScreenScaffold

/**
 * Settings, all on one page: the terminal's Font, the trusted Host Keys, the version, and the licences (whose GPL card links the source). Host Key trust is per host and Biometric Unlock is per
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
            TerminalSettingsSection()
            KnownHostsSection(knownHostsFile)
            AboutSections()
        }
    }
}
