package xyz.frentzel.caret.feature.session

import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.core.prefs.BellPreferences
import xyz.frentzel.caret.ssh.SshConnection

/**
 * The terminal's overflow, pinned at the chip rail's right edge, and the only thing in that strip
 * besides the chips. It replaced four rows of chrome for actions touched once a session or less.
 *
 * Reconnect stayed on the Sessions overview, where a session that is not connected is managed:
 * offering it inside the terminal of a session with no terminal to show would be an action on a
 * surface that cannot display its own result.
 *
 * [connection] is non-null only while the selected session is `CONNECTED`, gating the actions
 * that need a live channel. [onClose] is not gated - closing a session stuck mid-connect is exactly
 * when it is needed.
 *
 * Bell is a nested single-choice group carrying its value in the parent item's label, so the mode
 * reads without opening the submenu, which is the one thing the permanent toggle did well.
 */
@Composable
internal fun TerminalOverflowMenu(
    connection: SshConnection?,
    bellMode: BellMode,
    onBellMode: (BellMode) -> Unit,
    onClose: (() -> Unit)?,
    onSearch: () -> Unit,
    isLogging: Boolean,
    onStartLogging: (SshConnection) -> Unit,
    onStopLogging: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showingBell by remember { mutableStateOf(false) }

    Box {
        IconButton(
            onClick = {
                showingBell = false
                expanded = true
            },
        ) {
            Icon(painterResource(R.drawable.ic_sym_more_vert), contentDescription = "Session options")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (showingBell) {
                DropdownMenuItem(
                    text = { Text("Back") },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_sym_arrow_back),
                            contentDescription = null
                        )
                    },
                    onClick = { showingBell = false },
                )
                BellMode.entries.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(BellPreferences.modeName(mode)) },
                        // RadioButton carries the selected state to TalkBack as state; colour alone
                        // would not.
                        leadingIcon = { RadioButton(selected = mode == bellMode, onClick = null) },
                        onClick = {
                            onBellMode(mode)
                            showingBell = false
                        },
                    )
                }
            } else {
                DropdownMenuItem(
                    text = { Text(BellPreferences.label(bellMode)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_notifications), contentDescription = null) },
                    trailingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_sym_keyboard_arrow_right),
                            contentDescription = null
                        )
                    },
                    onClick = { showingBell = true },
                )
                if (onClose != null) {
                    DropdownMenuItem(
                        text = { Text("Close session") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sym_close), contentDescription = null) },
                        onClick = {
                            expanded = false
                            onClose()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Search") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_search), contentDescription = null) },
                    onClick = {
                        expanded = false
                        onSearch()
                    },
                )
                // Stop logging is reachable independent of `connection`, which is only non-null
                // while CONNECTED: a session already logging must stay stoppable through, say, a
                // reconnect, not just while the channel that started it is still up.
                if (isLogging) {
                    DropdownMenuItem(
                        text = { Text("Stop logging") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sym_stop_circle), contentDescription = null) },
                        onClick = {
                            expanded = false
                            onStopLogging()
                        },
                    )
                } else if (connection != null) {
                    DropdownMenuItem(
                        text = { Text("Log session to file…") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sym_save), contentDescription = null) },
                        onClick = {
                            expanded = false
                            onStartLogging(connection)
                        },
                    )
                }
            }
        }
    }
}
