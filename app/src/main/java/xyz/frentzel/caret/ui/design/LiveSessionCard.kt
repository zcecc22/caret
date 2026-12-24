package xyz.frentzel.caret.ui.design

import android.os.SystemClock
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.termux.terminal.TerminalEmulator
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.sample
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SessionSummary

/** How many lines of the screen a live session card previews. */
const val SESSION_PREVIEW_LINES = 3

/**
 * An open session on Home: its name, status and uptime, and a small window onto its screen (the last
 * few lines up to the cursor, mono, on the terminal's own background). Tap opens it; long-press
 * offers Reconnect (once it has ended) and Close.
 *
 * The preview reads the emulator on recomposition, which happens on Main like every other emulator
 * access, and recomposes on the connection's output tick, so it follows the session live.
 */
@OptIn(ExperimentalFoundationApi::class, FlowPreview::class)
@Composable
fun LiveSessionCard(
    name: String,
    summary: SessionSummary,
    onOpen: () -> Unit,
    onReconnect: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uptime = rememberUptimeText(summary.status, summary.connectedAtElapsedRealtime)
    // A preview, not a terminal: a few looks a second, or a busy session would keep Home redrawing.
    val tick by remember(summary.connection) { summary.connection.outputTick.sample(PREVIEW_REFRESH_MS) }
        .collectAsState(initial = 0)
    val preview = remember(tick, summary.status, summary.screen) {
        summary.screen?.let(::screenPreview).orEmpty()
    }
    val ended = summary.status == SessionStatus.DISCONNECTED || summary.status == SessionStatus.FAILED
    var menuOpen by remember { mutableStateOf(false) }

    Box(modifier) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            // Explicit: bg_1 is also surfaceVariant, so the default would be dim_0.
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier
                .width(SessionCardWidth)
                .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
                .semantics {
                    contentDescription = name
                    stateDescription = statusWord(summary.status)
                },
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusSquare(summary.status)
                    Text(
                        name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (summary.agentForwarding) AgentMarker()
                    MachineText(
                        uptime ?: statusWord(summary.status),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (uptime != null) MaterialTheme.colorScheme.onSurfaceVariant else statusColor(summary.status),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(PreviewHeight)
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(BadgeRadius))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    val shown = if (summary.status == SessionStatus.FAILED && summary.error != null) {
                        listOf(summary.error)
                    } else preview
                    shown.forEach { line ->
                        MachineText(
                            line,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 15.sp),
                            color = if (summary.status == SessionStatus.FAILED) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                        )
                    }
                    if (shown.isEmpty()) Spacer(Modifier.height(1.dp))
                }
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (ended) {
                DropdownMenuItem(
                    text = { Text("Reconnect") },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sym_login), contentDescription = null) },
                    onClick = { menuOpen = false; onReconnect() },
                )
            }
            DropdownMenuItem(
                text = { Text("Close") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_sym_close), contentDescription = null) },
                onClick = { menuOpen = false; onClose() },
            )
        }
    }
}

private const val PREVIEW_REFRESH_MS = 250L
private val SessionCardWidth = 248.dp
private val PreviewHeight = 64.dp

/** The screen's rows from the top to the cursor, trimmed, as [previewLines] wants them. Main thread only. */
private fun screenPreview(emulator: TerminalEmulator): List<String> {
    val lastCol = emulator.mColumns - 1
    val rows = (0..emulator.cursorRow.coerceIn(0, emulator.mRows - 1)).map { row ->
        emulator.getSelectedText(0, row, lastCol, row)
    }
    return previewLines(rows)
}

/**
 * The last [SESSION_PREVIEW_LINES] lines that have something on them, ending at the cursor's row:
 * blank rows at the end (a cleared screen, the space under a prompt) are dropped, trailing spaces
 * trimmed. Pure, so it is tested on the JVM.
 */
internal fun previewLines(rows: List<String>, max: Int = SESSION_PREVIEW_LINES): List<String> {
    val trimmed = rows.map { it.trimEnd() }
    val end = trimmed.indexOfLast { it.isNotEmpty() }
    if (end < 0) return emptyList()
    return trimmed.subList(0, end + 1).takeLast(max)
}

/**
 * `null` whenever the session isn't connected, which is exactly when
 * [SessionSummary.connectedAtElapsedRealtime] is null.
 *
 * The clock's origin deliberately does not live here. A "first observed connected" timestamp in a
 * `remember` would make the displayed uptime the age of the card: every visit to Sessions composes
 * a fresh one, so leaving and coming back would restart the count at `0s` on a connection up for
 * hours. SessionManager owns the origin, and its lifetime is the session's.
 */
@Composable
internal fun rememberUptimeText(status: SessionStatus, connectedAt: Long?): String? {
    if (status != SessionStatus.CONNECTED || connectedAt == null) return null

    var nowMillis by remember(connectedAt) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(connectedAt) {
        while (true) {
            nowMillis = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    return formatUptime(nowMillis - connectedAt)
}

/** Coarsens to the largest non-zero unit; seconds stop mattering after a few hours. */
fun formatUptime(elapsedMillis: Long): String {
    val totalSeconds = (elapsedMillis / 1_000).coerceAtLeast(0)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    return when {
        hours > 0 -> "%dh %02dm".format(hours, minutes)
        minutes > 0 -> "%dm %02ds".format(minutes, seconds)
        else -> "%ds".format(seconds)
    }
}
