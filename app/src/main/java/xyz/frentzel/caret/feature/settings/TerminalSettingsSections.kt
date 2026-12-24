package xyz.frentzel.caret.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.core.prefs.TerminalProfilePreferences
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.terminal.TerminalProfile
import xyz.frentzel.caret.ui.design.GroupedSection

/** The Font: all there is to set about the terminal. */
@Composable
fun TerminalSettingsSection() {
    val context = LocalContext.current
    val profile by rememberPrefState { TerminalProfilePreferences.get(it) }
    fun save(updated: TerminalProfile) = TerminalProfilePreferences.set(context, updated)

    GroupedSection(label = "Terminal") {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TerminalProfileFields(profile = profile, onChange = ::save)
        }
    }
}
