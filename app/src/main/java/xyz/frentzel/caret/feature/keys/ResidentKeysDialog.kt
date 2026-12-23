package xyz.frentzel.caret.feature.keys

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import xyz.frentzel.caret.ui.design.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.ssh.fido.ResidentKey
import xyz.frentzel.caret.ssh.fido.SecurityKeyFailed
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefusal
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefused
import xyz.frentzel.caret.ui.design.MachineText

/** The key type and base64 blob of a public key line: the same key, whatever its comment. */
internal fun publicKeyIdentity(publicKeyLine: String): String =
    publicKeyLine.trim().split(Regex("\\s+")).take(2).joinToString(" ")

internal fun securityKeyErrorMessage(e: Throwable): String? =
    when (e) {
        is SecurityKeyRefused -> when (e.reason) {
            SecurityKeyRefusal.CANCELLED -> null
            SecurityKeyRefusal.TIMED_OUT -> "No security key was connected in time."
            SecurityKeyRefusal.NO_SCREEN -> "Caret wasn't on screen to look for the security key."
        }
        is SecurityKeyFailed -> e.message
        else -> "The security key failed: ${e.message}"
    }

/** The resident SSH keys found on a security key; the ones already saved are shown but can't be ticked. */
@Composable
internal fun ResidentKeysDialog(
    found: List<ResidentKey>,
    alreadySaved: Set<String>,
    onDismiss: () -> Unit,
    onImport: (List<ResidentKey>) -> Unit,
) {
    val fresh = found.filter { publicKeyIdentity(it.publicKeyLine) !in alreadySaved }
    var picked by remember(found) { mutableStateOf(fresh.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Keys on the security key") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                found.forEach { key ->
                    val saved = key !in fresh
                    val ticked = key in picked
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = ticked,
                                enabled = !saved,
                                role = Role.Checkbox,
                                onValueChange = { picked = if (it) picked + key else picked - key },
                            )
                            .padding(vertical = 8.dp),
                        // A Checkbox without its own click handler has no touch padding, so it would
                        // sit against the text.
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = ticked, onCheckedChange = null, enabled = !saved)
                        Column {
                            Text(key.userName?.takeIf { it.isNotBlank() } ?: key.application)
                            MachineText(
                                listOfNotNull(key.application, key.type.substringBefore('@'), "already saved".takeIf { saved })
                                    .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Text(
                    "Caret saves the key handle, not a secret: the key still needs the security key to sign.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = picked.isNotEmpty(), onClick = { onImport(found.filter { it in picked }) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
