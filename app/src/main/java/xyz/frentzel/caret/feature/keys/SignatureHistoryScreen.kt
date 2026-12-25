package xyz.frentzel.caret.feature.keys

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.ssh.SignatureHistory
import xyz.frentzel.caret.ssh.SignatureRecord
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.EmptyState
import xyz.frentzel.caret.ui.design.GroupedRow
import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.destructiveButtonColors

/** What one Key was asked to sign, newest first, by day. */
@Composable
internal fun SignatureHistoryScreen(
    history: SignatureHistory,
    fingerprint: String,
    keyLabel: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(history) { withContext(Dispatchers.IO) { history.load() } }
    val all by history.records.collectAsState()
    val records = remember(all, fingerprint) { all?.filter { it.key == fingerprint } }
    var clearing by rememberSaveable { mutableStateOf(false) }

    ScreenScaffold(
        title = "Signature History",
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (!records.isNullOrEmpty()) TextButton(onClick = { clearing = true }) { Text("Clear") }
        },
    ) { innerPadding ->
        when {
            records == null -> Unit
            records.isEmpty() -> EmptyState(
                message = "No Signatures with $keyLabel yet. Logins and requests through Agent Forwarding appear here.",
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )
            else -> {
                val dates = remember(context) { DateFormat.getMediumDateFormat(context) }
                val times = remember(context) { DateFormat.getTimeFormat(context) }
                val days = remember(records) { records.groupBy { dates.format(Date(it.atMillis)) }.toList() }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    contentPadding = PaddingValues(horizontal = 16.dp + LocalReadableInset.current, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(days, key = { it.first }) { (day, ofDay) ->
                        GroupedSection(label = day) {
                            ofDay.forEach { record ->
                                GroupedRow(
                                    title = record.purpose,
                                    supporting = historyDetail(record, times.format(Date(record.atMillis))),
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            "Signatures with $keyLabel. Caret keeps the last 500 for all Keys, on this phone only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }

    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("Clear Signature History?") },
            text = { Text("Removes the history of $keyLabel. The Key stays.") },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = {
                    clearing = false
                    scope.launch(Dispatchers.IO) { history.forget(setOf(fingerprint)) }
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { clearing = false }) { Text("Cancel") } },
        )
    }
}

/** "14:02 · Requested by nas · Signed · 3 times", then the command the Host said it ran. */
internal fun historyDetail(record: SignatureRecord, time: String): String = listOfNotNull(
    time,
    record.requestedBy?.let { "Requested by $it" },
    if (record.signed) "Signed" else "Not signed",
    if (record.count > 1) "${record.count} times" else null,
).joinToString(" · ") + record.command?.let { "\n$it" }.orEmpty()
