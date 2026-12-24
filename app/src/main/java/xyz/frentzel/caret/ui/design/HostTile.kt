package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ssh.SessionStatus

/**
 * A server on Home's grid: its [HostBadge] on top, then its name and `user@host`
 * (plus `:port` when not 22), and a [StatusMarker] only while a session for it is live or
 * connecting. Tap connects, or opens the session already running; long-press opens the menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HostTile(
    displayName: String,
    identity: String,
    liveStatus: SessionStatus?,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    /** The badge's colour. Null is the default content colour. */
    accent: Color? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        shape = MaterialTheme.shapes.large,
        // Explicit content colour: bg_1 is also surfaceVariant, so the default would be dim_0.
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier =
            modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { menuExpanded = true },
                    onClickLabel = "Connect",
                    onLongClickLabel = "Server Options",
                ),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                HostBadge(displayName, accent)
                Spacer(Modifier.weight(1f))
                // Beside the badge, not under the address: a third line made a live tile taller
                // than the others in its grid row.
                if (liveStatus != null) StatusMarker(liveStatus, Modifier.align(Alignment.CenterVertically))
                // No ⋮ on every tile: long-press opens the menu (TalkBack offers it as "Server Options").
                // The empty box anchors the menu at the tile's top-right corner.
                Box(Modifier.size(1.dp)) {
                    HostMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        onConnect = onClick,
                        onEdit = onEdit,
                        onDuplicate = onDuplicate,
                        onDelete = onDelete,
                    )
                }
            }
            Column(
                modifier = Modifier.padding(top = 10.dp, end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                MachineText(
                    identity,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Delete is last and tinted `error`. It reports intent only; the confirmation is the caller's. */
@Composable
private fun HostMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
) {
    @Composable
    fun item(text: String, icon: Int, color: Color = Color.Unspecified, onClick: () -> Unit) = DropdownMenuItem(
        text = { Text(text, color = color) },
        leadingIcon = {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = color.takeOrElse { LocalContentColor.current },
            )
        },
        onClick = { onDismiss(); onClick() },
    )
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        item("Connect", R.drawable.ic_sym_login, onClick = onConnect)
        item("Edit", R.drawable.ic_sym_edit, onClick = onEdit)
        item("Duplicate", R.drawable.ic_sym_content_copy, onClick = onDuplicate)
        item("Delete", R.drawable.ic_sym_delete, MaterialTheme.colorScheme.error, onDelete)
    }
}
