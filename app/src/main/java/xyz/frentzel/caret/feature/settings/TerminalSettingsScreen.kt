package xyz.frentzel.caret.feature.settings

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
import xyz.frentzel.caret.ui.design.BackTopBar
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

    Column(modifier = modifier.fillMaxSize()) {
        BackTopBar(title = "Terminal", onBack = onBack)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalReadableInset.current)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSectionHeader("Profile", first = true)
            TerminalProfileFields(profile = profile, onChange = ::save)

            SettingsSectionHeader("Key row")
            SettingsSwitch(
                title = "Hide with a physical keyboard",
                description = "Hide the key row while a hardware keyboard is attached.",
                checked = hideKeyBarWithKeyboard,
                onCheckedChange = { SessionLayoutPreferences.setHideKeyBarWithKeyboard(context, it) },
            )

            SettingsSectionHeader("Sessions")
            SettingsRadioGroup(
                label = "Bell",
                options = BellMode.entries,
                selected = bellMode,
                labelOf = BellPreferences::modeName,
                onSelect = { BellPreferences.set(context, it) },
            )

            Spacer(modifier = Modifier.padding(bottom = 8.dp))
        }
    }
}
