package xyz.frentzel.caret.feature.settings

import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.PillSearchField
import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.destructiveButtonColors
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.ssh.KnownHostRow
import xyz.frentzel.caret.ssh.listKnownHosts
import xyz.frentzel.caret.ssh.removeKnownHost
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.FingerprintBlock
import xyz.frentzel.caret.ui.design.LocalReadableInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "KnownHostsScreen"

/**
 * Lists and removes trusted host keys from `known_hosts`. There is no add or edit here - the only
 * way a key gets trusted is the TOFU gate, which this screen does not touch.
 */
@Composable
fun KnownHostsScreen(
    knownHostsFile: File,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<KnownHostRow>>(emptyList()) }
    var pendingRemoval by remember { mutableStateOf<KnownHostRow?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf("") }

    suspend fun reload() {
        withContext(Dispatchers.IO) { runCatching { listKnownHosts(knownHostsFile) } }
            .onSuccess { rows = it; error = null }
            .onFailure {
                Log.w(TAG, "failed to list known_hosts", it)
                error = "Couldn't read the trusted Host Keys."
            }
    }

    LaunchedEffect(Unit) { reload() }

    ScreenScaffold(title = "Trusted Host Keys", onBack = onBack, modifier = modifier) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )
            }

            if (rows.isEmpty() && error == null) {
                Text(
                    "No trusted Host Keys yet. Connecting to a new server adds one here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = LocalReadableInset.current)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillSearchField(
                        value = filter,
                        onValueChange = { filter = it },
                        placeholder = "Host, Key Type or Fingerprint",
                    )
                    val query = filter.trim()
                    val shown = rows.filter { row ->
                        listOf(row.hostDisplay, row.keyType, row.fingerprint)
                            .any { it.contains(query, ignoreCase = true) }
                    }
                    if (shown.isNotEmpty()) {
                        GroupedSection {
                            shown.forEach { row ->
                                KnownHostRowItem(row = row, onRemove = { pendingRemoval = row })
                            }
                        }
                    }
                }
            }
        }
    }

    pendingRemoval?.let { row ->
        AlertDialog(
            onDismissRequest = { pendingRemoval = null },
            title = { Text("Forget this key?") },
            text = { Text("The next connection will prompt to trust it again.") },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = {
                    pendingRemoval = null
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { removeKnownHost(knownHostsFile, row.line) } }
                            .onSuccess { removed ->
                                error = if (removed) null else "That entry is already gone."
                                reload()
                            }
                            .onFailure {
                                Log.w(TAG, "failed to remove known_hosts entry", it)
                                error = "Couldn't remove that key."
                            }
                    }
                }) { Text("Forget") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemoval = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun KnownHostRowItem(row: KnownHostRow, onRemove: () -> Unit) {
    Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    // Host patterns and key types are machine text: mono, like user@host elsewhere.
                    MachineText(row.hostDisplay, style = MaterialTheme.typography.titleSmall)
                    MachineText(
                        row.marker?.let { "${row.keyType} · $it" } ?: row.keyType,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRemove) {
                    Icon(painterResource(R.drawable.ic_sym_delete), contentDescription = "Forget this key")
                }
            }
            FingerprintBlock(fingerprint = row.fingerprint, modifier = Modifier.padding(end = 12.dp))
        }
    }
}
