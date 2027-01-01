package xyz.frentzel.caret.feature.session

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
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
import kotlinx.coroutines.launch
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.terminal.KeyCap
import xyz.frentzel.caret.ui.design.AgentMarker
import xyz.frentzel.caret.ui.design.GroupedRow
import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.HostBadge
import xyz.frentzel.caret.ui.design.PillShape
import xyz.frentzel.caret.ui.design.StatusColors
import xyz.frentzel.caret.ui.design.StatusSquare
import xyz.frentzel.caret.ui.design.initials
import xyz.frentzel.caret.ui.design.rememberUptimeText
import xyz.frentzel.caret.ui.design.statusWord

/** One open session as the session key and the sheet show it. Not SessionSummary: that owns a connection. */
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
 * The terminal's only session control, the first key of the key row: the selected session's initials
 * as its letter, and its status in the corner where a keyboard prints a key's second character.
 * Tapping it opens [SessionSheet]. It replaced a top bar of tabs that cost three terminal lines.
 */
@Composable
fun SessionKey(current: SessionItem, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val word = statusWord(current.status)
    val interactionSource = remember { MutableInteractionSource() }
    KeyCap(
        interactionSource = interactionSource,
        modifier = modifier
            .clickable(interactionSource, indication = null, onClickLabel = "open Sessions", role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = buildString {
                    append(current.name).append(", ").append(word.lowercase())
                    if (count > 1) append(", ").append(count).append(" Sessions")
                }
            },
    ) {
        Text(
            initials(current.name),
            style = MaterialTheme.typography.titleMedium,
            color = current.accent ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.clearAndSetSemantics {},
        )
        StatusSquare(current.status, Modifier.align(Alignment.TopEnd).padding(5.dp))
    }
}

/**
 * Everything the terminal's top bar and its menu held: the open sessions (tap switches, x closes),
 * the way to Servers (also the system back), and this session's Signature History, Agent Forwarding and Close.
 *
 * [choosing] is the sheet after the shown Session closed, or its Shell ended: only where to go next. Close Session is
 * the bottom row, so left there a double tap would close the next Session too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionSheet(
    sessions: List<SessionItem>,
    selectedId: Long,
    onSelect: (Long) -> Unit,
    onCloseSession: (Long) -> Unit,
    onServers: () -> Unit,
    onStopForwarding: (Long) -> Unit,
    onSignatures: (SessionItem) -> Unit,
    onDismiss: () -> Unit,
    choosing: Boolean = false,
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
                    title = "Servers",
                    supporting = "Connect, Edit, Keys and Settings",
                    titleColor = MaterialTheme.colorScheme.primary,
                    leading = { Icon(painterResource(R.drawable.ic_sym_arrow_back), contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = { act(onServers) },
                )
            }
            if (!choosing) GroupedSection(label = "This Session") {
                val selected = sessions.firstOrNull { it.id == selectedId }
                selected?.negotiated?.let { ConnectionRow(it) }
                if (selected != null) GroupedRow(
                    title = "Signature History",
                    leading = { Icon(painterResource(R.drawable.ic_sym_history), contentDescription = null) },
                    onClick = { act { onSignatures(selected) } },
                )
                // The sheet stays: the row and the Session's agent marker going is the answer.
                if (selected?.agentForwarding == true) GroupedRow(
                    title = "Stop Agent Forwarding",
                    supporting = "Takes your Keys back from this Server and keeps the Session. To forward them again, connect from Servers.",
                    supportingMaxLines = 3,
                    leading = { Icon(painterResource(R.drawable.ic_key_off), contentDescription = null) },
                    onClick = { onStopForwarding(selectedId) },
                )
                GroupedRow(
                    title = "Close Session",
                    titleColor = MaterialTheme.colorScheme.error,
                    leading = { Icon(painterResource(R.drawable.ic_sym_close), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                    onClick = { onCloseSession(selectedId) },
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
