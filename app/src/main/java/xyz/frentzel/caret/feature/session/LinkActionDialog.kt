package xyz.frentzel.caret.feature.session

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import xyz.frentzel.caret.terminal.TerminalLink
import xyz.frentzel.caret.terminal.openableUri
import xyz.frentzel.caret.ui.design.AlertDialog

/** "Open" is offered only for an http(s) link or an IP (see [openableUri]); anything else is copy-only. */
@Composable
internal fun LinkActionDialog(
    link: TerminalLink,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(link.text) },
        text = { Text(if (link.openableUri() != null) "Open in browser or copy?" else "Copy this text?") },
        confirmButton = { TextButton(onClick = onCopy) { Text("Copy") } },
        dismissButton = {
            Row {
                if (link.openableUri() != null) TextButton(onClick = onOpen) { Text("Open") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
