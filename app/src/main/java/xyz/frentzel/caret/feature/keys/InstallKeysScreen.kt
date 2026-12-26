package xyz.frentzel.caret.feature.keys

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.core.crypto.hasSealedSecret
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.core.prefs.KeysUrlPreferences
import xyz.frentzel.caret.feature.home.alphabetical
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.AuthorizedKeys
import xyz.frentzel.caret.ssh.KeyInstallResult
import xyz.frentzel.caret.ssh.shownText
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.GroupedRow
import xyz.frentzel.caret.ui.design.GroupedSection
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.PickerRow
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.destructiveButtonColors

/**
 * Replaces the Keys that may sign in to the picked servers with one saved Key, or with those at a
 * URL. The Keys are listed before anything is sent, and each server says how it went.
 */
@Composable
internal fun InstallKeysScreen(
    installs: KeyInstalls,
    keyId: Long?,
    hosts: List<HostEntity>,
    credentialDao: CredentialDao,
    onInstall: (targets: List<HostEntity>, keys: AuthorizedKeys, signInWith: CredentialEntity?) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val credentialsFlow = remember(credentialDao) { credentialDao.observeAll() }
    val credentials by credentialsFlow.collectAsState(initial = emptyList())
    val saved = credentials.filter { it.isSshKey() && it.publicKeyText != null }

    var fromUrl by rememberSaveable { mutableStateOf(keyId == null) }
    var pickedKey by rememberSaveable { mutableStateOf(keyId) }
    var address by rememberSaveable { mutableStateOf(KeysUrlPreferences.get(context)) }
    var picked by rememberSaveable { mutableStateOf(emptyList<Long>()) }
    var signIn by rememberSaveable { mutableStateOf(false) }
    // Not saved: it must not come back by itself after Android restarted Caret.
    var confirming by remember { mutableStateOf(false) }

    val key = saved.firstOrNull { it.id == pickedKey }
    val savedKeys = remember(key?.publicKeyText) { key?.publicKeyText?.let { runCatching { AuthorizedKeys.parse(it) }.getOrNull() } }
    val keys = if (fromUrl) installs.fetched?.takeIf { it.first == address }?.second else savedKeys
    val targets = hosts.alphabetical().filter { it.id in picked }
    val canSignIn = !fromUrl && key?.hasSealedSecret() == true && targets.any { it.credentialId != key.id }

    ScreenScaffold(title = "Install Public Keys", onBack = onBack, modifier = modifier) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalReadableInset.current)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                listOf("Saved Key" to false, "From a URL" to true).forEachIndexed { index, (label, url) ->
                    SegmentedButton(
                        selected = fromUrl == url,
                        onClick = { fromUrl = url },
                        enabled = !installs.running,
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                    ) { Text(label) }
                }
            }
            if (fromUrl) {
                val error = installs.fetchError?.takeIf { it.first == address }?.second
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("URL of an authorized_keys File") },
                    placeholder = { Text("https://") },
                    supportingText = { error?.let { Text(it) } },
                    isError = error != null,
                    enabled = !installs.running,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    onClick = {
                        KeysUrlPreferences.set(context, address.trim())
                        installs.fetch(address)
                    },
                    enabled = address.isNotBlank() && !installs.fetching && !installs.running,
                ) { Text(if (installs.fetching) "Getting Public Keys…" else "Get Public Keys") }
            } else {
                PickerRow(
                    title = "Key",
                    value = {
                        Text(
                            key?.let(::credentialLabel) ?: if (saved.isEmpty()) "No Keys yet" else "Pick a Key",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) { dismiss ->
                    saved.forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(credentialLabel(choice)) },
                            enabled = !installs.running,
                            onClick = { pickedKey = choice.id; dismiss() },
                        )
                    }
                }
            }

            keys?.let { KeyList(it) }

            GroupedSection(
                label = "Servers",
                footer = "Replaces the server user's authorized_keys File; on OpenWrt, root's in /etc/dropbear. " +
                    "Caret then signs in again, and puts the old File back if that fails.",
            ) {
                if (hosts.isEmpty()) GroupedRow("No servers yet")
                hosts.alphabetical().forEach { host ->
                    ServerRow(
                        host = host,
                        picked = host.id in picked,
                        progress = installs.progress[host.id],
                        enabled = !installs.running,
                        onPick = { picked = if (it) picked + host.id else picked - host.id },
                    )
                }
            }

            if (canSignIn) SettingsSwitch(
                title = "Sign in with this Key from now on",
                description = "Checks the login with it, then uses it in place of each server's saved login. " +
                    "A Password it replaces is deleted from Caret.",
                checked = signIn,
                onCheckedChange = { signIn = it },
                enabled = !installs.running,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            Button(
                onClick = { confirming = true },
                enabled = keys != null && targets.isNotEmpty() && !installs.running,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(if (installs.running) "Installing…" else "Replace Keys") }
        }
    }

    if (confirming && keys != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Replace the Keys on ${counted(targets.size, "server")}?") },
            text = {
                Text(
                    (if (keys.keys.size == 1) "Only the Key listed" else "Only the ${keys.keys.size} Keys listed") +
                        " can sign in through authorized_keys afterwards. " +
                        "Every other Key in it is removed, for everyone who uses the same account.",
                )
            },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = {
                    confirming = false
                    onInstall(targets, keys, key.takeIf { canSignIn && signIn })
                }) { Text("Replace") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

private fun counted(count: Int, what: String) = "$count $what" + if (count == 1) "" else "s"

/** Every Key that will be let in: a name can be anything, the Fingerprint can't. */
@Composable
private fun KeyList(keys: AuthorizedKeys) {
    GroupedSection(label = counted(keys.keys.size, "Public Key")) {
        keys.keys.forEach { entry ->
            GroupedRow(
                title = entry.comment?.let(::shownText)?.takeIf { it.isNotEmpty() } ?: "No name",
                supporting = listOfNotNull(entry.key.type, entry.key.sha256Fingerprint, entry.options?.let { "Options: ${shownText(it)}" })
                    .joinToString("\n"),
                supportingIsMachineText = true,
                supportingMaxLines = 8,
            )
        }
    }
}

@Composable
private fun ServerRow(host: HostEntity, picked: Boolean, progress: InstallProgress?, enabled: Boolean, onPick: (Boolean) -> Unit) {
    val identity = "${host.username}@${host.hostname}" + if (host.port == 22) "" else ":${host.port}"
    val state = when (progress) {
        null -> null
        InstallProgress.Waiting -> "Waiting"
        InstallProgress.Running -> "Installing…"
        is InstallProgress.Done -> when (val result = progress.result) {
            is KeyInstallResult.Installed -> "Installed in ${result.path}." +
                if (result.withKey) "" else " Caret signs in with a Password here, so no Key was tested."
            is KeyInstallResult.Failed -> result.message
        }
    }
    Column {
        GroupedRow(
            title = host.label ?: host.hostname,
            supporting = identity,
            supportingIsMachineText = true,
            leading = { Checkbox(checked = picked, onCheckedChange = null, enabled = enabled) },
            modifier = Modifier.toggleable(value = picked, enabled = enabled, role = Role.Checkbox, onValueChange = onPick),
        )
        if (state != null) Text(
            state,
            style = MaterialTheme.typography.bodySmall,
            color = if ((progress as? InstallProgress.Done)?.result is KeyInstallResult.Failed) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface,
            // Under the name: past the row's inset, the checkbox and the gap.
            modifier = Modifier.padding(start = 52.dp, end = 16.dp, bottom = 12.dp),
        )
    }
}
