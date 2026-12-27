package xyz.frentzel.caret.feature.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.ssh.ConnectStep
import xyz.frentzel.caret.ssh.ConnectTrace
import xyz.frentzel.caret.ssh.StepState
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.StatusColors

/**
 * A failed connection says what happened and what to do next, in the middle of the terminal rather
 * than as a red line over an empty screen: Retry as the main action, Close as the way out.
 */
@Composable
internal fun FailedSessionCard(
    error: String,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    trace: ConnectTrace? = null,
    /** Set if Android's local network permission is what is missing. */
    onAllowLocalNetwork: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.widthIn(max = 420.dp),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Couldn't connect", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            if (trace?.target != null) ConnectChecklist(trace, error) else Text(error, style = MaterialTheme.typography.bodyMedium)
            if (onAllowLocalNetwork != null) {
                OutlinedButton(onClick = onAllowLocalNetwork, modifier = Modifier.fillMaxWidth()) { Text("Allow Access") }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onClose) { Text("Close Session") }
                Button(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

/**
 * Where the connection got to: every step of the target, done, failed or not reached, with [error]
 * under the one that failed. A jump host is one line unless it is the hop that failed.
 */
@Composable
private fun ConnectChecklist(trace: ConnectTrace, error: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (hop in trace.hops) {
            if (hop.isTarget) {
                for ((step, state) in hop.steps) {
                    StepRow(state, step.label(), detail = if (step == ConnectStep.REACH) hop.hostPort else null)
                    if (state == StepState.FAILED) FailureReason(error)
                }
            } else if (hop.failed) {
                StepRow(StepState.FAILED, "Jump Host", detail = hop.hostPort)
                for ((step, state) in hop.steps) {
                    StepRow(state, step.label(), indent = true)
                    if (state == StepState.FAILED) FailureReason(error, indent = true)
                }
            } else {
                val state = if (hop.steps.values.all { it == StepState.DONE }) StepState.DONE else StepState.NOT_REACHED
                StepRow(state, "Jump Host", detail = hop.hostPort)
            }
        }
    }
}

private fun ConnectStep.label(): String = when (this) {
    ConnectStep.REACH -> "Reach Server"
    ConnectStep.SECURE_CHANNEL -> "Secure Channel"
    ConnectStep.HOST_KEY -> "Host Key"
    ConnectStep.SIGN_IN -> "Sign In"
    ConnectStep.SHELL -> "Open Shell"
}

@Composable
private fun StepRow(state: StepState, label: String, detail: String? = null, indent: Boolean = false) {
    val (glyph, color, spoken) = when (state) {
        StepState.DONE -> Triple("✓", StatusColors.ok(), "done")
        StepState.FAILED -> Triple("✗", MaterialTheme.colorScheme.error, "failed")
        StepState.NOT_REACHED -> Triple("○", MaterialTheme.colorScheme.onSurfaceVariant, "not reached")
    }
    Row(
        modifier = Modifier
            .padding(start = if (indent) 20.dp else 0.dp)
            .clearAndSetSemantics { contentDescription = listOfNotNull(label, detail, spoken).joinToString(", ") },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MachineText(glyph, color = color, style = MaterialTheme.typography.bodyMedium)
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (state == StepState.NOT_REACHED) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        )
        if (detail != null) {
            MachineText(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FailureReason(error: String, indent: Boolean = false) {
    Text(
        error,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = if (indent) 44.dp else 24.dp, bottom = 2.dp),
    )
}
