package xyz.frentzel.caret.ui.design

import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Not [CollapsibleSection]: that owns its expanded state in `rememberSaveable`, and this state is a
 * persisted column the caller passes in. The always-present overflow button is what makes the menu
 * reachable without a touchscreen; long-press is the same menu, as on [HostCard].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupHeader(
    name: String,
    accent: Color,
    count: Int,
    collapsed: Boolean,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onToggle,
                onLongClick = { menuExpanded = true },
                onClickLabel = if (collapsed) "Expand" else "Collapse",
                onLongClickLabel = "Group options",
            )
            .padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(accent))
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                "($count)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painterResource(if (collapsed) R.drawable.ic_sym_expand_more else R.drawable.ic_sym_expand_less),
            contentDescription = null,
        )
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(painterResource(R.drawable.ic_sym_more_vert), contentDescription = "More options for $name")
            }
            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                DropdownMenuItem(
                    text = { Text("Edit") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_edit), contentDescription = null) },
                    onClick = { menuExpanded = false; onEdit() },
                )
                if (onMoveUp != null) {
                    DropdownMenuItem(
                        text = { Text("Move up") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sym_arrow_upward), contentDescription = null) },
                        onClick = { menuExpanded = false; onMoveUp() },
                    )
                }
                if (onMoveDown != null) {
                    DropdownMenuItem(
                        text = { Text("Move down") },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_sym_arrow_downward), contentDescription = null) },
                        onClick = { menuExpanded = false; onMoveDown() },
                    )
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_sym_delete),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                    },
                    onClick = { menuExpanded = false; onDelete() },
                )
            }
        }
    }
}
