package xyz.frentzel.caret.feature.keys

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.destructiveButtonColors

// Each takes the screen's [CoroutineScope]: its own would end with the dialog, in the middle of the work.

@Composable
internal fun RenameKeyDialog(
    key: CredentialEntity,
    credentialDao: CredentialDao,
    scope: CoroutineScope,
    onMessage: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by rememberSaveable(key.id) { mutableStateOf(key.label.orEmpty()) }
    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = { Text("Rename Key") },
        text = {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                label = { Text("Label") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                scope.launch {
                    runCatching { credentialDao.setLabel(key.id, label.ifBlank { null }) }
                        .onFailure { onMessage("Couldn't rename ${credentialLabel(key)}.") }
                }
            }) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text("Cancel") } },
    )
}

@Composable
internal fun RemoveUnusedKeysDialog(
    credentialDao: CredentialDao,
    hostDao: HostDao,
    scope: CoroutineScope,
    onMessage: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    // Fresh queries, not the observed lists - see HostDao.countHostsUsingCredential.
    val unused by produceState<List<CredentialEntity>?>(null) {
        val privateKeys = credentialDao.observeAll().first().filter { it.isSshKey() }
        value = unusedKeys(privateKeys, hostDao.observeAll().first())
    }
    val listed = unused
    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = { Text("Remove Unused Keys?") },
        text = {
            Text(
                when {
                    listed == null -> "Checking for Unused Keys…"
                    listed.isEmpty() -> "Every Key is in use now. Nothing to remove."
                    else -> listed.joinToString("\n") { credentialLabel(it) } +
                        "\n\nNo server signs in with these or forwards them. Their Private Keys are deleted " +
                        "from this device for good; Public Keys registered elsewhere stay valid."
                },
            )
        },
        confirmButton = {
            TextButton(
                colors = destructiveButtonColors(),
                enabled = !listed.isNullOrEmpty(),
                onClick = {
                    onDismiss()
                    scope.launch {
                        val removable = unusedKeys(listed.orEmpty(), hostDao.observeAll().first())
                        val gainedUse = listed.orEmpty().size - removable.size
                        val failures = removable.mapNotNull { key ->
                            runCatching { deleteKey(key, credentialDao) }.exceptionOrNull()?.let { credentialLabel(key) to it }
                        }
                        onMessage(listOfNotNull(
                            "Kept $gainedUse that gained a use since you looked.".takeIf { gainedUse > 0 },
                            failures.firstOrNull()?.let { (label, e) ->
                                "Couldn't delete $label: ${e.message}" +
                                    if (failures.size > 1) " (and ${failures.size - 1} more)" else ""
                            },
                        ).joinToString(" ").ifEmpty { null })
                    }
                },
            ) { Text("Remove") }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text("Cancel") } },
    )
}

@Composable
internal fun DeleteKeyDialog(
    key: CredentialEntity,
    credentialDao: CredentialDao,
    hostDao: HostDao,
    scope: CoroutineScope,
    onMessage: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    // A fresh query, not the observed list - see HostDao.countHostsUsingCredential.
    val forwardedBy by produceState<List<HostEntity>?>(null, key.id) {
        value = hostsForwardingKey(key.id, hostDao.observeAll().first())
    }
    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = { Text("Delete Key?") },
        text = {
            Text(
                listOfNotNull(
                    "Removes \"${credentialLabel(key)}\" from this device. Public Keys you've already registered elsewhere stay valid.",
                    forwardedBy?.let(::keyDeleteForwardingWarning),
                ).joinToString("\n\n"),
            )
        },
        confirmButton = {
            TextButton(colors = destructiveButtonColors(), enabled = forwardedBy != null, onClick = {
                onDismiss()
                scope.launch {
                    // Re-checked against the database, not the observed host list: that list
                    // starts empty, so a tap in the first frames after this screen is composed
                    // would otherwise pass the block and hit the RESTRICT foreign key.
                    val inUse = hostDao.countHostsUsingCredential(key.id)
                    if (inUse > 0) {
                        val usedBy = hostDao.observeAll().first().filter { it.credentialId == key.id }
                        onMessage(keyDeleteBlockReason(credentialLabel(key), usedBy) ?: keyDeleteBlockReason(credentialLabel(key), inUse))
                        return@launch
                    }
                    runCatching { deleteKey(key, credentialDao) }.onFailure {
                        // Not named as an in-use failure: the check above already ruled that
                        // out, so whatever is left is something this code does not know.
                        onMessage("Couldn't delete ${credentialLabel(key)}: ${it.message ?: "unknown error"}")
                    }
                }
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text("Cancel") } },
    )
}
