package xyz.frentzel.caret.core.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import xyz.frentzel.caret.ui.design.AlertDialog

/**
 * After the user refused a request of [session]'s agent, which is refused already: Android's prompt has
 * no room for a second button. Dismissing it keeps the forwarding, the answer that changes nothing.
 */
@Composable
fun StopForwardingDialog(session: String, onKeep: () -> Unit, onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text("Stop Agent Forwarding?") },
        text = {
            Text(
                "You refused a request from $session. Stopping takes your Keys back from this Server and keeps the " +
                    "Session. To forward them again, connect from Servers.",
            )
        },
        confirmButton = { TextButton(onClick = onStop) { Text("Stop Forwarding") } },
        dismissButton = { TextButton(onClick = onKeep) { Text("Keep Forwarding") } },
    )
}
