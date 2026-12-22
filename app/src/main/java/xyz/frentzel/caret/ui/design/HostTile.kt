package xyz.frentzel.caret.ui.design

import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
 * A server on Home's grid: its [HostBadge] and menu button on top, then its name and `user@host`
 * (plus `:port` when not 22), and a [StatusMarker] only while a session for it is live or
 * connecting. Tap connects, or opens the session already running.
 *
 * The overflow button exists because long-press alone is not discoverable. Its group submenu is
 * a further page of the same menu, since M3 Compose has no cascading-submenu component.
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
                    onLongClick = {
                        menuPage = HostMenuPage.MAIN
                        menuExpanded = true
                    },
                    onClickLabel = "Connect",
                    onLongClickLabel = "Host options",
                ),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                HostBadge(displayName, accent)
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(
                        onClick = {
                            menuPage = HostMenuPage.MAIN
                            menuExpanded = true
                        },
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_sym_more_vert),
                            contentDescription = "More options for $displayName",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                if (liveStatus != null) StatusMarker(liveStatus, Modifier.padding(top = 6.dp))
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
                        painterResource(R.drawable.ic_sym_arrow_back),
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
                        if (target.current) Icon(painterResource(R.drawable.ic_sym_check), contentDescription = "Current")
                    },
                    onClick = { onMoveTo(target) },
                )
            }
        } else {
            DropdownMenuItem(
                text = { Text("Connect") },
                leadingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_sym_login),
                        contentDescription = null
                    )
                },
                onClick = onConnect,
            )
            DropdownMenuItem(
                text = { Text("Edit") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_sym_edit), contentDescription = null) },
                onClick = onEdit,
            )
            DropdownMenuItem(
                text = { Text("Duplicate") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_sym_content_copy), contentDescription = null) },
                onClick = onDuplicate,
            )
            if (moveTargets.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text("Move to group") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_folder), contentDescription = null) },
                    trailingIcon = {
                        Icon(
                            painterResource(R.drawable.ic_sym_keyboard_arrow_right),
                            contentDescription = null
                        )
                    },
                    onClick = { onPage(HostMenuPage.GROUPS) },
                )
            }
            if (onMoveUp != null) {
                DropdownMenuItem(
                    text = { Text("Move up") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_arrow_upward), contentDescription = null) },
                    onClick = onMoveUp,
                )
            }
            if (onMoveDown != null) {
                DropdownMenuItem(
                    text = { Text("Move down") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_arrow_downward), contentDescription = null) },
                    onClick = onMoveDown,
                )
            }
            DropdownMenuItem(
                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                leadingIcon = {
                    Icon(
                        painterResource(R.drawable.ic_sym_delete),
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
