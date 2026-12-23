package xyz.frentzel.caret.feature.settings

import androidx.compose.ui.text.font.FontFamily
import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.ui.design.PickerRow
import androidx.compose.material3.DropdownMenuItem

/** A section's small capitals label, the same as [GroupedSection]'s, for sections that aren't grouped cards. */
@Composable
internal fun SettingsSectionHeader(title: String, first: Boolean = false) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = if (first) 8.dp else 24.dp, bottom = 2.dp),
    )
}

/** The trailing `>` of a row that opens another screen. Silent: the row's click label says it. */
@Composable
internal fun Chevron() {
    Icon(
        painterResource(R.drawable.ic_sym_keyboard_arrow_right),
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.clearAndSetSemantics {},
    )
}

@Composable
internal fun SettingsSwitch(
    title: String,
    description: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    // 0 inside a card that is already padded: the row is still 48dp, the touch minimum.
    verticalPadding: Dp = 8.dp,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .toggleable(
                    value = checked,
                    enabled = enabled,
                    role = Role.Switch,
                    onValueChange = onCheckedChange,
                )
                .padding(vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            if (description != null) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** One row naming [title] and the [selected] option; tapping it opens a menu of [options]. */
@Composable
internal fun <T> SettingsPicker(
    title: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    /** A face per option to draw its name in (the Font picker); null keeps the UI sans. */
    fontOf: (T) -> FontFamily? = { null },
) {
    PickerRow(
        title = title,
        modifier = modifier,
        value = {
            Text(labelOf(selected), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        },
    ) { dismiss ->
        options.forEach { option ->
            DropdownMenuItem(
                text = { Text(labelOf(option), fontFamily = fontOf(option)) },
                onClick = { dismiss(); onSelect(option) },
                trailingIcon = if (option == selected) {
                    { Icon(painterResource(R.drawable.ic_sym_check), contentDescription = "Selected", tint = MaterialTheme.colorScheme.primary) }
                } else {
                    null
                },
            )
        }
    }
}
