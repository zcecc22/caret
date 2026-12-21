package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Card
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
import xyz.frentzel.caret.ssh.SessionStatus

/** A null [accent] is "No group". */
data class HostMoveTarget(val name: String, val accent: Color?, val current: Boolean, val onMove: () -> Unit)

private enum class HostMenuPage { MAIN, GROUPS }

/**
 * Name and status on row 1, `user@host` (plus `:port` when not 22) on row 2, nothing else in or under the card. Cards
 * were once twice as tall as their content, with each host's scripts as free-floating boxes
 * underneath, so a handful of hosts filled the screen. Natural height is now ~68dp.
 *
 * StatusMarker appears inline only while a session for this host is live or transitioning.
 *
 * The overflow button exists because long-press alone is not discoverable. Its group submenu is
 * a further page of the same menu, since M3 Compose has no cascading-submenu component.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HostCard(
    displayName: String,
    identity: String,
    liveStatus: SessionStatus?,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    /** Row accent. Null renders the icon in the default content colour. */
    accent: Color? = null,
    /** Null in every sort mode but manual. */
    onMoveUp: (() -> Unit)? = null,
    onMoveDown: (() -> Unit)? = null,
    /** Empty hides "Move to group". */
    moveTargets: List<HostMoveTarget> = emptyList(),
) {
    var menuExpanded by remember { mutableStateOf(false) }
    // Reset on every open so the menu never reappears mid-submenu.
    var menuPage by remember { mutableStateOf(HostMenuPage.MAIN) }

    Card(
        modifier =
            modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        menuPage = HostMenuPage.MAIN
                        menuExpanded = true
                    },
                    onClickLabel = "Connect",
                    onLongClickLabel = "Host options",
                ),
    ) {
        // The overflow sits outside row 1: an IconButton pads itself to a 48dp touch target, which
        // would make that row 48dp tall on its own and push the card to ~90dp.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.Dns,
                contentDescription = null,
                tint = accent ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (liveStatus != null) StatusMarker(liveStatus)
                }
                MachineText(
                    identity,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                IconButton(
                    onClick = {
                        menuPage = HostMenuPage.MAIN
                        menuExpanded = true
                    },
                ) {
                    Icon(
                        Icons.Outlined.MoreVert,
                        contentDescription = "More options for $displayName"
                    )
                }
                HostMenu(
                    expanded = menuExpanded,
                    page = menuPage,
                    moveTargets = moveTargets,
                    onDismiss = { menuExpanded = false },
                    onPage = { menuPage = it },
                    onConnect = { menuExpanded = false; onClick() },
                    onEdit = { menuExpanded = false; onEdit() },
                    onDuplicate = { menuExpanded = false; onDuplicate() },
                    onMoveUp = onMoveUp?.let { up -> { menuExpanded = false; up() } },
                    onMoveDown = onMoveDown?.let { down -> { menuExpanded = false; down() } },
                    onDelete = { menuExpanded = false; onDelete() },
                    onMoveTo = { target -> menuExpanded = false; target.onMove() },
                )
            }
        }
    }
}

/** Delete is last and tinted `error`. It reports intent only; the confirmation is the caller's. */
@Composable
private fun HostMenu(
    expanded: Boolean,
    page: HostMenuPage,
    moveTargets: List<HostMoveTarget>,
    onDismiss: () -> Unit,
    onPage: (HostMenuPage) -> Unit,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDelete: () -> Unit,
    onMoveTo: (HostMoveTarget) -> Unit,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (page != HostMenuPage.MAIN) {
            DropdownMenuItem(
                text = { Text("Back") },
                leadingIcon = {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = null
                    )
                },
                onClick = { onPage(HostMenuPage.MAIN) },
            )
        }
        if (page == HostMenuPage.GROUPS) {
            moveTargets.forEach { target ->
                DropdownMenuItem(
                    text = { Text(target.name) },
                    leadingIcon = {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                            target.accent?.let {
                                Box(Modifier.size(12.dp).clip(CircleShape).background(it))
                            }
                        }
                    },
                    trailingIcon = {
                        if (target.current) Icon(Icons.Outlined.Check, contentDescription = "Current")
                    },
                    onClick = { onMoveTo(target) },
                )
            }
        } else {
            DropdownMenuItem(
                text = { Text("Connect") },
                leadingIcon = {
                    Icon(
                        Icons.AutoMirrored.Outlined.Login,
                        contentDescription = null
                    )
                },
                onClick = onConnect,
            )
            DropdownMenuItem(
                text = { Text("Edit") },
                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                onClick = onEdit,
            )
            DropdownMenuItem(
                text = { Text("Duplicate") },
                leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                onClick = onDuplicate,
            )
            if (moveTargets.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Move to group") },
                    leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null) },
                    trailingIcon = {
                        Icon(
                            Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                            contentDescription = null
                        )
                    },
                    onClick = { onPage(HostMenuPage.GROUPS) },
                )
            }
            if (onMoveUp != null) {
                DropdownMenuItem(
                    text = { Text("Move up") },
                    leadingIcon = { Icon(Icons.Outlined.ArrowUpward, contentDescription = null) },
                    onClick = onMoveUp,
                )
            }
            if (onMoveDown != null) {
                DropdownMenuItem(
                    text = { Text("Move down") },
                    leadingIcon = { Icon(Icons.Outlined.ArrowDownward, contentDescription = null) },
                    onClick = onMoveDown,
                )
            }
            DropdownMenuItem(
                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp),
                    )
                },
                onClick = onDelete,
            )
        }
    }
}
