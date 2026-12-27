package xyz.frentzel.caret.feature.keys

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSecurityKey
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.HardwareKeyState
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ui.design.FingerprintBlock

@Composable
internal fun KeyCard(
    key: CredentialEntity,
    usage: String,
    hardware: Map<String, HardwareKeyState?>,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onConfirmSignatures: (Boolean) -> Unit,
    onRename: () -> Unit,
    onInstall: () -> Unit,
    onHistory: (fingerprint: String) -> Unit,
    onShareProof: () -> Unit,
    onDelete: () -> Unit,
) {
    val fingerprint = remember(key.publicKeyText) { key.publicKeyText?.let(SshPublicKey::fromLine)?.sha256Fingerprint }
    val name = credentialLabel(key)
    val description = keyDescription(key, hardware = hardware)
    val state = key.keystoreAlias?.let { hardware[it] }
    var menuOpen by remember { mutableStateOf(false) }
    Card(
        shape = MaterialTheme.shapes.large,
        // Explicit content colour: bg_1 is also surfaceVariant, so the default would be dim_0.
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                KeyBadge()
                Column(modifier = Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        // A CA-signed key is accepted wherever that CA is trusted, not just by the
                        // hosts counted here, so the count alone understates its reach.
                        keySubtitle(listOf(description, usage).filter { it.isNotEmpty() }.joinToString(" · ")),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            painterResource(R.drawable.ic_sym_more_vert),
                            contentDescription = "More for $name",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_sym_edit), contentDescription = null) },
                            onClick = { menuOpen = false; onRename() },
                        )
                        if (fingerprint != null) DropdownMenuItem(
                            text = { Text("Add or Remove on Servers") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_sym_login), contentDescription = null) },
                            onClick = { menuOpen = false; onInstall() },
                        )
                        if (fingerprint != null) DropdownMenuItem(
                            text = { Text("Signature History") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_sym_history), contentDescription = null) },
                            onClick = { menuOpen = false; onHistory(fingerprint) },
                        )
                        if (state?.hasProof == true) DropdownMenuItem(
                            text = { Text("Share Proof") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_sym_share), contentDescription = null) },
                            onClick = { menuOpen = false; onShareProof() },
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = {
                                Icon(
                                    painterResource(R.drawable.ic_sym_delete),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = { menuOpen = false; onDelete() },
                        )
                    }
                }
            }
            if (fingerprint != null) {
                FingerprintBlock(fingerprint = fingerprint, modifier = Modifier.padding(end = 12.dp))
            }
            if (state?.needsFingerprint == true) {
                Text(
                    "Fingerprint enforced by the security chip",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(end = 12.dp, top = 8.dp, bottom = 12.dp),
                )
                // A security key asks for its own touch on every signature.
            } else if (!key.isSecurityKey()) {
                // Explained once, under the list, instead of on every card.
                SettingsSwitch(
                    title = "Confirm Signatures",
                    description = null,
                    checked = key.confirmEachSignature,
                    onCheckedChange = onConfirmSignatures,
                    modifier = Modifier.padding(end = 12.dp),
                    verticalPadding = 0.dp,
                )
            }
            // Pulled up by 12dp: the switch row and the buttons each carry their own 48dp touch
            // height, so the card's spacing on top of both left a visible hole between them.
            Row(Modifier.pullUp(12.dp)) {
                TextButton(
                    onClick = onCopy,
                    enabled = key.publicKeyText != null,
                    contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                    modifier = Modifier.semantics { contentDescription = "Copy Public Key of $name" },
                ) {
                    Icon(painterResource(R.drawable.ic_sym_content_copy), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text("Copy Public Key")
                }
                TextButton(
                    onClick = onShare,
                    enabled = key.publicKeyText != null,
                    contentPadding = ButtonDefaults.TextButtonWithIconContentPadding,
                    modifier = Modifier.semantics { contentDescription = "Share Public Key of $name" },
                ) {
                    Icon(painterResource(R.drawable.ic_sym_share), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Spacer(Modifier.size(ButtonDefaults.IconSpacing))
                    Text("Share")
                }
            }
        }
    }
}

/** A key's mark, the same rounded square as a server's badge, with a key in the primary colour. */
@Composable
private fun KeyBadge() {
    val primary = MaterialTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(MaterialTheme.shapes.small)
            .background(primary.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ic_sym_vpn_key), contentDescription = null, tint = primary, modifier = Modifier.size(22.dp))
    }
}

/** Draws this [amount] higher and takes that much less height, so what follows moves up too. */
private fun Modifier.pullUp(amount: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = amount.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) { placeable.place(0, -shift) }
}
