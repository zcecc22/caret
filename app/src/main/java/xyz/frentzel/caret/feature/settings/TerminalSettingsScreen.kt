package xyz.frentzel.caret.feature.settings

import xyz.frentzel.caret.ui.design.GroupedSection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.core.prefs.BellPreferences
import xyz.frentzel.caret.core.prefs.SessionLayoutPreferences
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.terminal.TerminalProfile
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.LocalReadableInset

/** Font, cursor, key row and bell: a pushed screen rather than groups on the main Settings scroll. */
@Composable
fun TerminalSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bellMode by rememberPrefState { BellPreferences.get(it) }
    val hideKeyBarWithKeyboard by rememberPrefState { SessionLayoutPreferences.getHideKeyBarWithKeyboard(it) }

    val profile by rememberPrefState { TerminalProfilePreferences.get(it) }
    fun save(updated: TerminalProfile) = TerminalProfilePreferences.set(context, updated)

    ScreenScaffold(title = "Terminal", onBack = onBack, modifier = modifier) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalReadableInset.current)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                GroupedSection(label = "Profile") {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TerminalProfileFields(profile = profile, onChange = ::save)
                    }
                }
                GroupedSection(label = "Key row") {
                    SettingsSwitch(
                        title = "Hide with a physical keyboard",
                        description = "Hide the Key Row while a hardware keyboard is attached.",
                        checked = hideKeyBarWithKeyboard,
                        onCheckedChange = { SessionLayoutPreferences.setHideKeyBarWithKeyboard(context, it) },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                GroupedSection(label = "Sessions") {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        SettingsPicker(
                            title = "Bell",
                            options = BellMode.entries,
                            selected = bellMode,
                            labelOf = BellPreferences::modeName,
                            onSelect = { BellPreferences.set(context, it) },
                        )
                    }
                }
            }
        }
    }
}
