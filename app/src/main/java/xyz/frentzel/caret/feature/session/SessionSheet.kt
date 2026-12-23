package xyz.frentzel.caret.feature.session

import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.ui.design.StatusColors
import androidx.compose.foundation.BorderStroke
import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.core.prefs.BellPreferences
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ui.design.AgentMarker
import xyz.frentzel.caret.ui.design.GroupedRow
import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.HostBadge
import xyz.frentzel.caret.ui.design.initials
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.PillShape
import xyz.frentzel.caret.ui.design.StatusSquare
import xyz.frentzel.caret.ui.design.rememberUptimeText
import xyz.frentzel.caret.ui.design.statusWord

/** One open session as the pill and the sheet show it. Not SessionSummary: that owns a connection. */
data class SessionItem(
    val id: Long,
    val name: String,
    val status: SessionStatus,
    val accent: Color? = null,
    val agentForwarding: Boolean = false,
    val connectedAt: Long? = null,
    /** What this session's connection negotiated; null until it is connected. */
    val negotiated: Negotiated? = null,
)

/**
 * The terminal's only session control, at the left end of the key row (or floating, with a hardware
 * keyboard): the selected session's status and initials, and how many are open. Tapping it opens
 * [SessionSheet]. It replaced a top bar of tabs that cost three terminal lines.
 */
@Composable
fun SessionPill(current: SessionItem, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val word = statusWord(current.status)
    Surface(
        onClick = onClick,
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = buildString {
                append(current.name).append(", ").append(word.lowercase())
                if (count > 1) append(", ").append(count).append(" sessions")
            }
            role = Role.Button
            onClick(label = "open sessions") { onClick(); true }
        },
        shape = PillShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxHeight().padding(horizontal = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusSquare(current.status)
            Text(
                initials(current.name),
                style = MaterialTheme.typography.labelLarge,
                color = current.accent ?: MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clearAndSetSemantics {},
            )
            if (count > 1) {
                MachineText(count.toString(), style = MaterialTheme.typography.labelMedium, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

/**
 * Everything the terminal's top bar and its menu held: the open sessions (tap switches, x closes),
 * New session, and this session's Search, Bell, logging and Close. Back to Servers is the system back.
 *
 * [canLog] is true only while the session is connected; Stop logging stays reachable through a
 * reconnect, and Close through a stuck connect.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionSheet(
    sessions: List<SessionItem>,
    selectedId: Long,
    onSelect: (Long) -> Unit,
    onCloseSession: (Long) -> Unit,
    onNewSession: () -> Unit,
    onSearch: () -> Unit,
    bellMode: BellMode,
    onBellMode: (BellMode) -> Unit,
    isLogging: Boolean,
    canLog: Boolean,
    onStartLogging: () -> Unit,
    onStopLogging: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    fun act(block: () -> Unit) {
        onDismiss()
        block()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            GroupedSection(label = "Sessions") {
                sessions.forEach { session ->
                    SessionRow(
                        session = session,
                        selected = session.id == selectedId,
                        onClick = { act { onSelect(session.id) } },
                        onClose = { onCloseSession(session.id) },
                    )
                }
                GroupedRow(
                    title = "New session",
                    titleColor = MaterialTheme.colorScheme.primary,
                    leading = { Icon(painterResource(R.drawable.ic_sym_add), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = { act(onNewSession) },
                )
            }
            GroupedSection(label = "This session") {
                sessions.firstOrNull { it.id == selectedId }?.negotiated?.let { ConnectionRow(it) }
                GroupedRow(
                    title = "Search",
                    leading = { Icon(painterResource(R.drawable.ic_sym_search), contentDescription = null) },
                    onClick = { act(onSearch) },
                )
                BellRow(bellMode, onBellMode)
                if (isLogging) {
                    GroupedRow(
                        title = "Stop logging",
                        leading = { Icon(painterResource(R.drawable.ic_sym_stop_circle), contentDescription = null) },
                        onClick = { act(onStopLogging) },
                    )
                } else if (canLog) {
                    GroupedRow(
                        title = "Log session to file…",
                        leading = { Icon(painterResource(R.drawable.ic_sym_save), contentDescription = null) },
                        onClick = { act(onStartLogging) },
                    )
                }
                GroupedRow(
                    title = "Close session",
                    titleColor = MaterialTheme.colorScheme.error,
                    leading = { Icon(painterResource(R.drawable.ic_sym_close), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { act { onCloseSession(selectedId) } },
                )
            }
        }
    }
}

@Composable
private fun SessionRow(session: SessionItem, selected: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val word = statusWord(session.status)
    val uptime = rememberUptimeText(session.status, session.connectedAt)
    GroupedRow(
        title = session.name,
        modifier = Modifier.semantics {
            this.selected = selected
            stateDescription = if (session.agentForwarding) "$word, agent forwarded" else word
        },
        supporting = listOfNotNull(word, uptime).joinToString(" · "),
        supportingIsMachineText = true,
        titleColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        leading = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                StatusSquare(session.status)
                HostBadge(session.name, session.accent, size = 32.dp)
            }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (session.agentForwarding) AgentMarker(Modifier.clearAndSetSemantics {})
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_sym_close), contentDescription = "Close ${session.name}")
                }
            }
        },
        onClick = onClick,
    )
}

/**
 * What the connection negotiated, in mono: key exchange, cipher, MAC (only for a cipher that needs
 * one) and host key algorithm, short names (no `-sha256`, `@openssh.com`). A Quantum-safe badge
 * when the key exchange is a post-quantum hybrid. Tapping copies the full names, for a bug report.
 */
@Composable
private fun ConnectionRow(negotiated: Negotiated) {
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val full = listOfNotNull(negotiated.kex, negotiated.cipher, negotiated.mac, negotiated.hostKey).joinToString(" · ")
    GroupedRow(
        title = "Connection",
        modifier = Modifier.semantics {
            if (negotiated.postQuantum) stateDescription = "Quantum-safe"
        },
        supporting = connectionSummary(negotiated),
        supportingIsMachineText = true,
        // Room for every name in full beside the badge: a cut host key algorithm says nothing.
        supportingMaxLines = 4,
        leading = { Icon(painterResource(R.drawable.ic_sym_vpn_key), contentDescription = null) },
        trailing = if (negotiated.postQuantum) {
            { QuantumSafeBadge(Modifier.clearAndSetSemantics {}) }
        } else {
            null
        },
        onClick = {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Connection algorithms", full))) }
            // Android 13+ confirms clipboard writes itself.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, "Algorithms copied", Toast.LENGTH_SHORT).show()
            }
        },
    )
}

/** Short algorithm names for the narrow sheet: the suffixes that only repeat what the name implies. */
internal fun connectionSummary(negotiated: Negotiated): String =
    listOfNotNull(negotiated.kex, negotiated.cipher, negotiated.mac, negotiated.hostKey).joinToString(" · ") { name ->
        name.substringBefore('@').removeSuffix("-etm").replace(Regex("-sha(256|512)$"), "")
    }

@Composable
private fun QuantumSafeBadge(modifier: Modifier = Modifier) {
    val ok = StatusColors.ok()
    Surface(
        modifier = modifier,
        shape = PillShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = ok,
        border = BorderStroke(1.dp, ok),
    ) {
        Text(
            "Quantum-safe",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** The bell mode cycles in place: one row, its value as the supporting text. */
@Composable
private fun BellRow(mode: BellMode, onBellMode: (BellMode) -> Unit) {
    val modes = BellMode.entries
    GroupedRow(
        title = "Bell",
        supporting = BellPreferences.modeName(mode),
        leading = { Icon(painterResource(R.drawable.ic_sym_notifications), contentDescription = null) },
        onClick = { onBellMode(modes[(modes.indexOf(mode) + 1) % modes.size]) },
    )
}
