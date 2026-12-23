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
            SecurityKeyRefusal.TIMED_OUT -> "No Security Key was connected in time."
            SecurityKeyRefusal.NO_SCREEN -> "Caret wasn't on screen to look for the Security Key."
        }
        is SecurityKeyFailed -> e.message
        else -> "The Security Key failed: ${e.message}"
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
        title = { Text("Keys on the Security Key") },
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
                            val (title, detail) = residentKeyLines(key.userName, key.application, key.type)
                            Text(title)
                            MachineText(
                                listOfNotNull(detail, "already saved".takeIf { saved }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                Text(
                    "Caret saves the Key handle, not a secret: the Key still needs the Security Key to sign.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = picked.isNotEmpty(), onClick = { onImport(found.filter { it in picked }) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * A resident key's row: its user name, else its application, as the title; the subtitle says only
 * what the title doesn't (the application if it isn't the title, and not a bare default `ssh:`),
 * then the Key Type.
 */
internal fun residentKeyLines(userName: String?, application: String, type: String): Pair<String, String> {
    val user = userName?.takeIf { it.isNotBlank() }
    val title = user ?: application
    val app = application.takeIf { user != null && it != "ssh:" }
    return title to listOfNotNull(app, type.substringBefore('@')).joinToString(" · ")
}
