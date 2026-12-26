package xyz.frentzel.caret.feature.keys

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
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
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.ssh.SignatureHistory
import xyz.frentzel.caret.ssh.SignatureRecord
import xyz.frentzel.caret.ssh.wire.SshPublicKey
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
    val scope = rememberCoroutineScope()
    LaunchedEffect(history) { withContext(Dispatchers.IO) { history.load() } }
    val all by history.records.collectAsState()
    val records = remember(all, fingerprint) { all?.filter { it.key == fingerprint } }
    var clearing by rememberSaveable { mutableStateOf(false) }

    HistoryScreen(
        records = records,
        empty = "No Signatures with $keyLabel yet. Logins and requests through Agent Forwarding appear here.",
        footer = "Signatures with $keyLabel. Caret keeps the last 500 for all Keys, on this phone only.",
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (!records.isNullOrEmpty()) TextButton(onClick = { clearing = true }) { Text("Clear") }
        },
    )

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

/** What one Session signed, or refused to: its own login, and what its server asked for. */
@Composable
internal fun SessionSignaturesScreen(
    history: SignatureHistory,
    sessionId: Long,
    sessionName: String,
    credentialDao: CredentialDao,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val all by history.records.collectAsState()
    val credentialsFlow = remember(credentialDao) { credentialDao.observeAll() }
    val credentials by credentialsFlow.collectAsState(initial = emptyList())
    val names = remember(credentials) {
        credentials.mapNotNull { key ->
            key.publicKeyText?.let(SshPublicKey::fromLine)?.let { SignatureHistory.fingerprintOf(it) to credentialLabel(key) }
        }.toMap()
    }
    HistoryScreen(
        records = remember(all, sessionId) { all.orEmpty().filter { it.session == sessionId } },
        empty = "Nothing was signed for $sessionName in this Session.",
        footer = "What this Session signed or was refused, among the last 500 Signatures. Each Key's own history stays after the Session.",
        onBack = onBack,
        modifier = modifier,
        keyName = { names[it.key] ?: it.key },
    )
}

@Composable
private fun HistoryScreen(
    records: List<SignatureRecord>?,
    empty: String,
    footer: String,
    onBack: () -> Unit,
    modifier: Modifier,
    keyName: (SignatureRecord) -> String? = { null },
    actions: @Composable RowScope.() -> Unit = {},
) {
    val context = LocalContext.current
    ScreenScaffold(
        title = "Signature History",
        onBack = onBack,
        modifier = modifier,
        actions = actions,
    ) { innerPadding ->
        when {
            records == null -> Unit
            records.isEmpty() -> EmptyState(
                message = empty,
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
                                    supporting = historyDetail(record, times.format(Date(record.atMillis)), keyName(record)),
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            footer,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }
}

/** "14:02 · Requested by nas · Signed · 3 times", then the command the Host said it ran. */
internal fun historyDetail(record: SignatureRecord, time: String, keyName: String? = null): String = listOfNotNull(
    time,
    record.requestedBy?.let { "Requested by $it" },
    (if (record.signed) "Signed" else "Not signed") + keyName?.let { " with $it" }.orEmpty(),
    if (record.count > 1) "${record.count} times" else null,
).joinToString(" · ") + record.command?.let { "\n$it" }.orEmpty()
