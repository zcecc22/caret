package xyz.frentzel.caret.feature.host

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.feature.keys.keyDescription
import xyz.frentzel.caret.feature.keys.rememberHardwareStates
import xyz.frentzel.caret.feature.settings.SettingsSectionHeader
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.HardwareKeyState
import xyz.frentzel.caret.ui.design.CollapsibleSection
import xyz.frentzel.caret.ui.design.ColorSwatch
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.PickerRow
import xyz.frentzel.caret.ui.design.TagColors

@Composable
internal fun ServerFields(form: HostEditorState) {
    SettingsSectionHeader("Server", first = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = form.hostname,
            onValueChange = form::enterHostname,
            label = { Text("Hostname") },
            isError = !isHostname(form.hostname),
            supportingText = if (isHostname(form.hostname)) null else {
                { Text("Enter only a Hostname or IP address") }
            },
            keyboardOptions =
                KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                ),
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
            value = form.port,
            onValueChange = { form.port = it },
            label = { Text("Port") },
            isError = form.port.isNotEmpty() && validPort(form.port) == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            modifier = Modifier.width(96.dp),
        )
    }
    OutlinedTextField(
        value = form.username,
        onValueChange = { form.username = it },
        label = { Text("Username") },
        keyboardOptions =
            KeyboardOptions(
                keyboardType = KeyboardType.PasswordVisible,
                autoCorrectEnabled = false,
            ),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentType = ContentType.Username },
    )

    // Where to connect first, how it is named after.
    OutlinedTextField(
        value = form.label,
        onValueChange = { form.label = it },
        label = { Text("Label (optional)") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
internal fun ConnectionFields(form: HostEditorState, hostDao: HostDao, storedKeys: List<CredentialEntity>?) {
    val hostsFlow = remember(hostDao) { hostDao.observeAll() }
    val allHosts by hostsFlow.collectAsState(initial = emptyList())
    val hardware = rememberHardwareStates(storedKeys.orEmpty())
    CollapsibleSection("Connection") {
        // Excludes this server itself. A longer cycle takes walking the whole chain, which
        // resolveProxyChain does at connect time with a clear error.
        val jumpHost = allHosts.firstOrNull { it.id == form.proxyJumpHostId }
        PickerRow(
            title = "Jump Host (ProxyJump)",
            value = {
                if (jumpHost == null) DimText("Connect directly") else HostChoice(jumpHost)
            },
        ) { dismiss ->
            DropdownMenuItem(
                text = { Text("Connect directly") },
                onClick = { form.proxyJumpHostId = null; dismiss() },
            )
            allHosts.filter { it.id != form.hostId }.forEach { candidate ->
                DropdownMenuItem(
                    text = { HostChoice(candidate) },
                    onClick = { form.proxyJumpHostId = candidate.id; dismiss() },
                )
            }
        }
        Text(
            "Connects through another saved server first; its own Jump Host, if any, comes before it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        SettingsSwitch(
            title = "Agent Forwarding",
            // The risk, in one sentence: the AGENT badge and per-connection detail are in the README.
            description = "While you're connected, anything on the Host running as you, or as root, " +
                    "can use the Keys picked below.",
            checked = form.agentForwarding,
            onCheckedChange = { form.agentForwarding = it },
        )
        if (form.agentForwarding) {
            val privateKeys = storedKeys.orEmpty().filter { it.isSshKey() }
            Text("Keys to forward", style = MaterialTheme.typography.labelLarge)
            privateKeys.forEach { key ->
                val picked = key.id in form.agentKeyIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp)
                        .toggleable(
                            value = picked,
                            role = Role.Checkbox,
                            onValueChange = { form.agentKeyIds = if (it) form.agentKeyIds + key.id else form.agentKeyIds - key.id },
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = picked, onCheckedChange = null)
                    KeyChoice(key, forwarded = true, hardware = hardware)
                }
            }
            if (storedKeys != null) {
                if (privateKeys.isEmpty()) {
                    DimText("No Keys yet. Add one in Keys, from the Key icon on Servers; until then nothing will be forwarded.")
                } else if (privateKeys.none { it.id in form.agentKeyIds }) {
                    DimText("No Keys selected: nothing will be forwarded.")
                }
            }
        }

        SettingsSwitch(
            title = "Allow Legacy Algorithms",
            description = "Adds weaker Key Exchanges, ciphers and MACs for old servers and network gear.",
            checked = form.allowLegacyAlgorithms,
            onCheckedChange = { form.allowLegacyAlgorithms = it },
        )
    }
}

@Composable
internal fun AppearanceFields(form: HostEditorState) {
    CollapsibleSection("Appearance") {
        Text("Colour", style = MaterialTheme.typography.labelLarge)
        // Seven swatches (none + six): two rows, 4 + 3, not a row of six and a straggler.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
            maxItemsInEachRow = 4,
        ) {
            ColorSwatch(
                argb = null,
                description = "No colour",
                selected = form.color == null,
                onClick = { form.color = null },
            )
            TagColors.argb.forEachIndexed { i, swatch ->
                ColorSwatch(
                    argb = swatch,
                    description = TagColors.names.getOrElse(i) { "Colour ${i + 1}" },
                    selected = form.color == swatch,
                    onClick = { form.color = swatch },
                )
            }
        }
        DimText("Marks this server in the list and in its open Sessions.")
    }
}

@Composable
internal fun KeyChoice(key: CredentialEntity, hardware: Map<String, HardwareKeyState?>, forwarded: Boolean = false) {
    Column(modifier = Modifier.padding(start = 8.dp)) {
        Text(credentialLabel(key), style = MaterialTheme.typography.titleSmall)
        Text(
            keyDescription(key, forwarded, hardware),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (key.certificate != null && !forwarded) {
            Text(
                "Accepted wherever its CA is trusted, not just here.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
internal fun DimText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A nickname is a human label; the fallback user@host:port is machine-asserted identity. */
@Composable
private fun HostChoice(host: HostEntity) {
    val label = host.label
    if (label != null) {
        Text(label)
    } else {
        MachineText("${host.username}@${host.hostname}:${host.port}")
    }
}
