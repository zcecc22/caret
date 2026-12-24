package xyz.frentzel.caret.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.core.prefs.BellPreferences
import xyz.frentzel.caret.core.prefs.ClipboardPreferences
import xyz.frentzel.caret.core.prefs.SessionLayoutPreferences
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.core.prefs.WheelSpeed
import xyz.frentzel.caret.core.prefs.WheelSpeedPreferences
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.terminal.TerminalProfile
import xyz.frentzel.caret.ui.design.GroupedSection

/** Font, Cursor, Key Row and Bell: sections of the one Settings page. */
@Composable
fun TerminalSettingsSections() {
    val context = LocalContext.current
    val bellMode by rememberPrefState { BellPreferences.get(it) }
    val serversMayWriteClipboard by rememberPrefState { ClipboardPreferences.getServersMayWrite(it) }
    val wheelSpeed by rememberPrefState { WheelSpeedPreferences.get(it) }
    val hideKeyBarWithKeyboard by rememberPrefState { SessionLayoutPreferences.getHideKeyBarWithKeyboard(it) }

    val profile by rememberPrefState { TerminalProfilePreferences.get(it) }
    fun save(updated: TerminalProfile) = TerminalProfilePreferences.set(context, updated)

    GroupedSection(label = "Terminal") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TerminalProfileFields(profile = profile, onChange = ::save)
        }
    }
    GroupedSection(label = "Key Row") {
        SettingsSwitch(
            title = "Hide with a Physical Keyboard",
            description = "Hide the Key Row while a Physical Keyboard is attached.",
            checked = hideKeyBarWithKeyboard,
            onCheckedChange = { SessionLayoutPreferences.setHideKeyBarWithKeyboard(context, it) },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
    GroupedSection(
        label = "Sessions",
        footer = "Wheel speed: match the program's own scroll step (tmux with mouse on, vim) so the text follows your finger.",
    ) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            SettingsPicker(
                title = "Bell",
                options = BellMode.entries,
                selected = bellMode,
                labelOf = BellPreferences::modeName,
                onSelect = { BellPreferences.set(context, it) },
            )
            SettingsPicker(
                title = "Wheel speed",
                options = WheelSpeed.entries,
                selected = wheelSpeed,
                labelOf = { it.label },
                onSelect = { WheelSpeedPreferences.set(context, it) },
            )
            SettingsSwitch(
                title = "Servers can copy to Clipboard",
                description = "Lets a program in the open Session, such as tmux, set this phone's Clipboard.",
                checked = serversMayWriteClipboard,
                onCheckedChange = { ClipboardPreferences.setServersMayWrite(context, it) },
            )
        }
    }
}
