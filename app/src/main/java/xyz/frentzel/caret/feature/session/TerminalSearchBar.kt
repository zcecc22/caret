package xyz.frentzel.caret.feature.session

import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.PillSearchField
import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Only whether the bar is showing - the query, matches and current index live with the terminal that owns them. */
internal class TerminalSearchController {
    var open by mutableStateOf(false)
        private set

    fun show() {
        open = true
    }

    fun hide() {
        open = false
    }
}

/** [key] a fresh instance per session, e.g. the selected session id, so switching tabs doesn't leave the bar open over a session that was never searched. */
@Composable
internal fun rememberTerminalSearchController(key: Any?): TerminalSearchController =
    remember(key) { TerminalSearchController() }

/** "Search" in [TerminalOverflowMenu] shows this above the terminal. Up/down jump between matches by scrolling; highlighting the match itself is a later step. */
@Composable
internal fun TerminalSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchCount: Int,
    matchIndex: Int,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Enter goes to the next match, as in a browser's find bar.
        PillSearchField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = "Search Scrollback",
            modifier = Modifier.weight(1f),
            onSubmit = onNext.takeIf { matchCount > 0 },
        )
        MachineText(
            if (matchCount == 0) "0 of 0" else "${matchIndex + 1} of $matchCount",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        IconButton(onClick = onPrevious, enabled = matchCount > 0) {
            Icon(painterResource(R.drawable.ic_sym_keyboard_arrow_up), contentDescription = "Previous match")
        }
        IconButton(onClick = onNext, enabled = matchCount > 0) {
            Icon(painterResource(R.drawable.ic_sym_keyboard_arrow_down), contentDescription = "Next match")
        }
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_sym_close), contentDescription = "Close search")
        }
    }
}
