package xyz.frentzel.caret.feature.session

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.PillSearchField

/** Shown above the terminal by Search in the session sheet. Up and down go from match to match. */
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
            Icon(painterResource(R.drawable.ic_sym_keyboard_arrow_up), contentDescription = "Previous Match")
        }
        IconButton(onClick = onNext, enabled = matchCount > 0) {
            Icon(painterResource(R.drawable.ic_sym_keyboard_arrow_down), contentDescription = "Next Match")
        }
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_sym_close), contentDescription = "Close Search")
        }
    }
}
