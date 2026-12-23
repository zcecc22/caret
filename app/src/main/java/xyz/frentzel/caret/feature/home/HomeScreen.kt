package xyz.frentzel.caret.feature.home

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import xyz.frentzel.caret.feature.session.sessionDisplayName
import xyz.frentzel.caret.ui.design.GroupedRow
import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.LargeTitleBar
import xyz.frentzel.caret.ui.design.PillSearchField
import xyz.frentzel.caret.ui.design.PillShape
import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.destructiveButtonColors
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.prefs.HostListPreferences
import xyz.frentzel.caret.core.prefs.HostSort
import xyz.frentzel.caret.core.prefs.rememberPrefState
import xyz.frentzel.caret.feature.host.hostDeleteBlockReason
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SessionSummary
import xyz.frentzel.caret.ui.design.ChromeMonoFontFamily
import xyz.frentzel.caret.ui.design.ColorSwatch
import xyz.frentzel.caret.ui.design.EmptyState
import xyz.frentzel.caret.ui.design.GroupHeader
import xyz.frentzel.caret.ui.design.HostTile
import xyz.frentzel.caret.ui.design.HostMoveTarget
import xyz.frentzel.caret.ui.design.LiveSessionCard
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.MachineText
import kotlinx.coroutines.launch


private val ScreenMargin = 16.dp

private val SectionGap = 24.dp

/** Tiles are at least this wide: two columns on a phone, more on a tablet or unfolded foldable. */
private val TileMinWidth = 160.dp

private val TileGap = 12.dp

/**
 * The app's start screen and the root of its navigation: a search field that also quick-connects,
 * open sessions as live cards, recents, then saved servers as tiles in groups.
 *
 * One lazy grid and nothing wrapping it, so the large title collapses as it scrolls. That makes the
 * hoisting load-bearing: an item scrolled out of a lazy grid leaves composition, so [searchQuery]
 * lives in the screen's scope. Inside the item lambdas it would clear whatever the user had typed.
 *
 * The deletion confirmation belongs here. [HostTile] only reports that the user asked. The RESTRICT
 * pre-check that names dependent hosts runs before the dialog, so a blocked delete shows its reason
 * rather than a Delete button; `MainActivity` checks again against the database.
 *
 * [recents] is recently connected saved hosts. Quick-connect history is something this app does not
 * store. A chip that merely refilled the field would ignore the host's saved credential and prompt
 * for a password, making a saved host connect worse from the shortcut than from its own card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    hosts: List<HostEntity>,
    recents: List<HostEntity>,
    modifier: Modifier = Modifier,
    liveSessions: List<SessionSummary> = emptyList(),
    onQuickConnect: (QuickConnectTarget) -> Unit,
    onConnectSaved: (HostEntity) -> Unit,
    onOpenSession: (Long) -> Unit = {},
    onReconnectSession: (Long) -> Unit = {},
    onCloseSession: (Long) -> Unit = {},
    onOpenKeys: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onAddHost: () -> Unit,
    onEditHost: (HostEntity) -> Unit,
    onDeleteHost: (HostEntity) -> Unit,
    onDuplicateHost: (HostEntity) -> Unit = {},
    groups: List<GroupEntity> = emptyList(),
    onUpdateGroup: (GroupEntity) -> Unit = {},
    onDeleteGroup: (GroupEntity) -> Unit = {},
    onSetHostPositions: suspend (Map<Long, Int>) -> Unit = {},
    onSetGroupPositions: suspend (Map<Long, Int>) -> Unit = {},
    onMoveToGroup: (HostEntity, groupId: Long?) -> Unit = { _, _ -> },
) {
    // Hoisted because a LazyColumn item leaving composition would take the user's typing with it.
    var hostPendingDelete by remember { mutableStateOf<HostEntity?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var groupBeingEdited by remember { mutableStateOf<GroupEntity?>(null) }
    var groupPendingDelete by remember { mutableStateOf<GroupEntity?>(null) }
    val sort by rememberPrefState { HostListPreferences.sort(it) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val visibleHosts = hosts.filter { hostMatches(it, searchQuery) }
    val searching = searchQuery.isNotBlank()
    // Any text parses (a bare word is root@word), so the offer waits for an @ or for no saved
    // server to match: typing part of a saved server's name should find it, not offer a new one.
    val quickConnectTarget = parseQuickConnect(searchQuery)
        ?.takeIf { '@' in searchQuery || visibleHosts.isEmpty() }
    // Built from visibleHosts so a header's count is what is shown under it.
    val sections = buildSections(visibleHosts, groups, sort).filter {
        !searching || it.group == null || it.hosts.isNotEmpty()
    }
    // A move while filtered would renumber only the visible rows and collide with the hidden ones.
    val movable = sort == HostSort.MANUAL && !searching
    val groupIds = sections.mapNotNull { it.group?.id }
    val fullSpan: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        // MainActivity's Scaffold already applied the status and nav bar insets. This Scaffold only
        // places the top bar, so the default safeDrawing would apply them twice.
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            LargeTitleBar(
                title = "Servers",
                scrollBehavior = scrollBehavior,
                actions = {
                    IconButton(onClick = onAddHost) {
                        Icon(painterResource(R.drawable.ic_sym_add), contentDescription = "Add server")
                    }
                    IconButton(onClick = onOpenKeys) {
                        Icon(painterResource(R.drawable.ic_sym_vpn_key), contentDescription = "Keys")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(painterResource(R.drawable.ic_sym_settings), contentDescription = "Settings")
                    }
                    HostsOverflow(
                        sort = sort,
                        onSort = { picked ->
                            if (picked == HostSort.MANUAL && sort != HostSort.MANUAL) {
                                // Seeded before the pref flips, or the list renders unseeded for a frame.
                                scope.launch {
                                    // Unfiltered, so a search in progress doesn't leave hidden hosts unseeded.
                                    val shown = buildSections(hosts, groups, sort)
                                    onSetGroupPositions(positionsFor(shown.mapNotNull { it.group?.id }))
                                    shown.forEach { onSetHostPositions(positionsFor(it.hosts.map { h -> h.id })) }
                                    HostListPreferences.setSort(context, picked)
                                }
                            } else {
                                HostListPreferences.setSort(context, picked)
                            }
                        },
                    )
                },
            )
        },
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = TileMinWidth),
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(
                start = ScreenMargin + LocalReadableInset.current,
                end = ScreenMargin + LocalReadableInset.current,
                top = 4.dp,
                bottom = 24.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(TileGap),
            verticalArrangement = Arrangement.spacedBy(TileGap),
        ) {
            item(key = "search", span = fullSpan) {
                PillSearchField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search or user@host",
                    onSubmit = quickConnectTarget?.let { target -> { onQuickConnect(target) } },
                )
            }

            if (quickConnectTarget != null) {
                item(key = "quickConnect", span = fullSpan) {
                    GroupedSection {
                        GroupedRow(
                            title = "Connect to",
                            supporting = quickConnectTarget.let {
                                "${it.username}@${it.host}" + if (it.port == 22) "" else ":${it.port}"
                            },
                            supportingIsMachineText = true,
                            leading = {
                                Icon(
                                    painterResource(R.drawable.ic_sym_login),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            },
                            onClick = { onQuickConnect(quickConnectTarget) },
                        )
                    }
                }
            }

            if (liveSessions.isNotEmpty() && !searching) {
                item(key = "sessions", span = fullSpan) {
                    Column(
                        modifier = Modifier.padding(top = SectionGap),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SectionLabel("Open sessions")
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(TileGap)) {
                            items(liveSessions, key = { it.id }) { session ->
                                LiveSessionCard(
                                    name = sessionDisplayName(session.hostId, session.label, hosts),
                                    summary = session,
                                    onOpen = { onOpenSession(session.id) },
                                    onReconnect = { onReconnectSession(session.id) },
                                    onClose = { onCloseSession(session.id) },
                                )
                            }
                        }
                    }
                }
            }

            if (recents.isNotEmpty() && !searching) {
                item(key = "recents", span = fullSpan) {
                    Column(
                        modifier = Modifier.padding(top = SectionGap),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        SectionLabel("Recent")
                        // FlowRow over a LazyRow: a horizontally scrolling row hides its overflow
                        // off the right edge. Capped at one line, so saved servers stay on the
                        // first screenful.
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            maxLines = 1,
                        ) {
                            recents.forEach { host ->
                                AssistChip(
                                    onClick = { onConnectSaved(host) },
                                    shape = PillShape,
                                    // A host with no label falls back to its hostname, which is
                                    // machine truth, hence MachineText on that branch.
                                    label = {
                                        val label = host.label
                                        if (label != null) Text(label) else MachineText(host.hostname)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (hosts.isEmpty()) {
                item(key = "empty", span = fullSpan) {
                    EmptyState(
                        message = "No servers yet. Add one, or type user@host above to connect once.",
                        actionLabel = "Add server",
                        onAction = onAddHost,
                        modifier = Modifier.padding(top = SectionGap),
                    )
                }
            } else if (visibleHosts.isEmpty() && quickConnectTarget == null) {
                item(key = "noMatch", span = fullSpan) { EmptyState(message = "No servers match \"$searchQuery\".") }
            }

            sections.forEachIndexed { sectionIndex, section ->
                val group = section.group
                val hostIds = section.hosts.map { it.id }
                if (group != null) {
                    item(key = "group-${group.id}", span = fullSpan) {
                        val index = groupIds.indexOf(group.id)
                        GroupHeader(
                            name = group.name,
                            accent = Color(group.color),
                            count = section.hosts.size,
                            collapsed = group.collapsed && !searching,
                            onToggle = { onUpdateGroup(group.copy(collapsed = !group.collapsed)) },
                            onEdit = { groupBeingEdited = group },
                            onDelete = { groupPendingDelete = group },
                            onMoveUp = if (movable && index > 0) {
                                { scope.launch { onSetGroupPositions(positionsFor(swapped(groupIds, index, -1))) } }
                            } else null,
                            onMoveDown = if (movable && index < groupIds.lastIndex) {
                                { scope.launch { onSetGroupPositions(positionsFor(swapped(groupIds, index, 1))) } }
                            } else null,
                            modifier = Modifier.padding(top = if (sectionIndex == 0) SectionGap else 8.dp),
                        )
                    }
                } else if (groupIds.isNotEmpty() || sectionIndex == 0) {
                    // Without a header of its own the block reads as more rows of the group above it.
                    item(key = "ungrouped", span = fullSpan) {
                        val top = Modifier.padding(top = if (sectionIndex == 0) SectionGap else 8.dp)
                        if (groupIds.isEmpty()) {
                            SectionLabel("Servers", top)
                        } else {
                            UngroupedHeader(count = section.hosts.size, modifier = top)
                        }
                    }
                }
                if (group == null || searching || !group.collapsed) {
                    itemsIndexed(section.hosts, key = { _, host -> "host-${host.id}" }) { index, host ->
                        val session = liveSessions.firstOrNull { it.hostId == host.id }
                        HostTile(
                            displayName = host.label ?: host.hostname,
                            identity = "${host.username}@${host.hostname}" +
                                    if (host.port == 22) "" else ":${host.port}",
                            // A CLOSED or FAILED session is not a state of the host: its card above
                            // has the error and Reconnect.
                            liveStatus = session?.status?.takeIf { it in TRANSITIONAL_OR_LIVE },
                            onClick = {
                                if (session != null) onOpenSession(session.id) else onConnectSaved(host)
                            },
                            onEdit = { onEditHost(host) },
                            onDuplicate = { onDuplicateHost(host) },
                            accent = (host.color ?: group?.color)?.let { Color(it) },
                            onMoveUp = if (movable && index > 0) {
                                { scope.launch { onSetHostPositions(positionsFor(swapped(hostIds, index, -1))) } }
                            } else null,
                            onMoveDown = if (movable && index < hostIds.lastIndex) {
                                { scope.launch { onSetHostPositions(positionsFor(swapped(hostIds, index, 1))) } }
                            } else null,
                            onDelete = { hostPendingDelete = host },
                            moveTargets = if (groups.isEmpty()) emptyList() else {
                                (listOf(null) + groups).map { target ->
                                    HostMoveTarget(
                                        name = target?.name ?: "No group",
                                        accent = target?.let { Color(it.color) },
                                        current = host.groupId == target?.id,
                                        onMove = { if (host.groupId != target?.id) onMoveToGroup(host, target?.id) },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    hostPendingDelete?.let { host ->
        val blockReason = hostDeleteBlockReason(host, hosts.filter { it.proxyJumpHostId == host.id })
        if (blockReason != null) {
            AlertDialog(
                onDismissRequest = { hostPendingDelete = null },
                title = { Text("Can't delete server") },
                text = { Text(blockReason) },
                confirmButton = { TextButton(onClick = { hostPendingDelete = null }) { Text("OK") } },
            )
            return@let
        }
        AlertDialog(
            onDismissRequest = { hostPendingDelete = null },
            title = { Text("Delete server?") },
            text = {
                Text(
                    "Removes “${host.label ?: host.hostname}”. Can't be undone.",
                )
            },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = {
                    onDeleteHost(host)
                    hostPendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = {
                    hostPendingDelete = null
                }) { Text("Cancel") }
            },
        )
    }

    groupBeingEdited?.let { group ->
        GroupEditDialog(
            group = group,
            onSave = {
                onUpdateGroup(it)
                groupBeingEdited = null
            },
            onDismiss = { groupBeingEdited = null },
        )
    }

    groupPendingDelete?.let { group ->
        AlertDialog(
            onDismissRequest = { groupPendingDelete = null },
            title = { Text("Delete group?") },
            text = { Text("Removes “${group.name}”. Its servers are kept and become ungrouped.") },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = {
                    onDeleteGroup(group)
                    groupPendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { groupPendingDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun GroupEditDialog(group: GroupEntity, onSave: (GroupEntity) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(group.name) }
    var color by remember { mutableIntStateOf(group.color) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Eight swatches don't fit one row of 48dp targets in a dialog: two even rows of four.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    maxItemsInEachRow = 4,
                ) {
                    GroupEntity.SWATCHES.forEachIndexed { i, swatch ->
                        ColorSwatch(
                            argb = swatch,
                            description = GroupEntity.SWATCH_NAMES.getOrElse(i) { "Colour ${i + 1}" },
                            selected = color == swatch,
                            onClick = { color = swatch },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = { onSave(group.copy(name = name.trim(), color = color)) },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Live or transitioning - the only states a [HostTile] shows a marker for. */
private val TRANSITIONAL_OR_LIVE =
    setOf(SessionStatus.CONNECTED, SessionStatus.CONNECTING, SessionStatus.RECONNECTING)

/** The sort order, straight from a sort button: it was the only item of a ⋮ menu. */
@Composable
private fun HostsOverflow(
    sort: HostSort,
    onSort: (HostSort) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.ic_sym_sort), contentDescription = "Sort servers")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            HostSort.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.label) },
                    trailingIcon = {
                        if (mode == sort) {
                            Icon(
                                painterResource(R.drawable.ic_sym_check),
                                contentDescription = "Selected",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSort(mode)
                    },
                )
            }
        }
    }
}

/** Shaped like a group header, with a hollow dot: it is the group of servers in no group. */
@Composable
private fun UngroupedHeader(count: Int, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(12.dp).border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape))
        Text("Ungrouped", style = MaterialTheme.typography.titleSmall)
        Text("($count)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A small capitalised label over a block of Home, aligned with the tiles' edge. */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // 16dp, like the group headers and GroupedSection labels below it.
        modifier = modifier.padding(start = 16.dp),
    )
}
