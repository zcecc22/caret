package xyz.frentzel.caret.feature.keys

import xyz.frentzel.caret.feature.settings.SettingsPicker
import xyz.frentzel.caret.core.db.entities.signatureConfirmation
import xyz.frentzel.caret.core.db.entities.SignatureConfirmation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import android.content.ClipData
import android.content.Intent
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardOptions
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.destructiveButtonColors
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.ui.design.ChromeMonoFontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.activity.ComponentActivity
import xyz.frentzel.caret.core.crypto.BiometricAuthException
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.isBiometricCancellation
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSecurityKey
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.HardwareKeyLevel
import xyz.frentzel.caret.ssh.HardwareKeyResult
import xyz.frentzel.caret.ssh.generateHardwareKey
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.ssh.publicKeyLineOf
import xyz.frentzel.caret.ssh.readKeyText
import xyz.frentzel.caret.ssh.fido.ResidentKey
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.fido.downloadResidentKeys
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ui.design.EmptyState
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.FingerprintBlock
import xyz.frentzel.caret.ui.design.LocalReadableInset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Keys destination: private keys as standalone assets, independent of any host.
 *
 * Passwords and keyboard-interactive rows are filtered out because they are a host's own secret
 * with no management surface. Only the public half and its fingerprint are ever displayed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeysScreen(
    onBack: () -> Unit,
    credentialDao: CredentialDao,
    credentialVault: CredentialVault,
    hostDao: HostDao,
    keyFormats: KeyFormats,
    biometricGate: BiometricGate,
    securityKeyGate: SecurityKeyGate,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current as ComponentActivity
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current

    val keys = credentialDao.observeAll().collectAsState(initial = emptyList()).value
        .filter { it.isSshKey() }
    val hardwareLevels = rememberHardwareLevels(keys)
    val hostsOrNull by hostDao.observeAll().collectAsState<List<HostEntity>, List<HostEntity>?>(initial = null)
    val hosts = hostsOrNull.orEmpty()

    var moreMenuOpen by remember { mutableStateOf(false) }
    var addMenuOpen by rememberSaveable { mutableStateOf(false) }
    var generating by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }
    var residentKeys by remember { mutableStateOf<List<ResidentKey>?>(null) }
    var renamingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var removingUnused by rememberSaveable { mutableStateOf(false) }
    var fallbackOpen by rememberSaveable { mutableStateOf(false) }
    var fallbackLabel by rememberSaveable { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            message = null
        }
    }

    ScreenScaffold(
        title = "Keys",
        onBack = onBack,
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        actions = {
            IconButton(onClick = { addMenuOpen = true }) {
                Icon(painterResource(R.drawable.ic_sym_add), contentDescription = "Add Key")
            }
            DropdownMenu(expanded = addMenuOpen, onDismissRequest = { addMenuOpen = false }) {
                DropdownMenuItem(
                    text = { Text("Generate a Key") },
                    onClick = { addMenuOpen = false; generating = true },
                )
                DropdownMenuItem(
                    text = { Text("Import a Key") },
                    onClick = { addMenuOpen = false; importing = true },
                )
                DropdownMenuItem(
                    text = { Text("Load from Security Key") },
                    onClick = {
                        addMenuOpen = false
                        message = null
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) { downloadResidentKeys(securityKeyGate, "Keys stored on your Security Key") }
                            }.onSuccess { found ->
                                if (found.isEmpty()) message = "No SSH Keys are stored on that Security Key." else residentKeys = found
                            }.onFailure { message = securityKeyErrorMessage(it) }
                        }
                    },
                )
            }
            // A removal is not where anyone looks in an "Add" menu, and a text button crowded the bar:
            // its own overflow, shown only while there is something to remove.
            if (hostsOrNull != null && unusedKeys(keys, hosts).isNotEmpty()) {
                Box {
                    IconButton(onClick = { moreMenuOpen = true }) {
                        Icon(painterResource(R.drawable.ic_sym_more_vert), contentDescription = "More options")
                    }
                    DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Remove unused Keys") },
                            onClick = { moreMenuOpen = false; removingUnused = true },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (keys.isEmpty()) {
                EmptyState(
                    message = "No Keys yet. Once you have one, pick it as a server's login in the server editor.",
                    actionLabel = "Generate a Key",
                    onAction = { generating = true },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp + LocalReadableInset.current, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(keys, key = { it.id }) { key ->
                        KeyCard(
                            key = key,
                            usage = keyUsageSummary(key.id, hosts),
                            hardwareLevels = hardwareLevels,
                            onCopy = {
                                message = null
                                scope.launch {
                                    key.publicKeyText?.let {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Public Key", it)))
                                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) message = "Public Key copied."
                                    }
                                }
                            },
                            onShare = {
                                key.publicKeyText?.let {
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, it)
                                    }
                                    activity.startActivity(Intent.createChooser(send, null))
                                }
                            },
                            onSignatureConfirmation = { picked ->
                                scope.launch {
                                    message = setSignatureConfirmation(key, picked, activity, biometricGate, credentialDao)
                                }
                            },
                            onRename = { message = null; renamingId = key.id },
                            onDelete = {
                                val usedBy = hosts.filter { it.credentialId == key.id }
                                val blocked = keyDeleteBlockReason(credentialLabel(key), usedBy)
                                message = blocked
                                if (blocked == null) deletingId = key.id
                            },
                        )
                    }
                    item {
                        // Inset like a grouped section's footer. Confirm Signatures explains
                        // itself in its picker; this says only what the cards can't.
                        Text(
                            "Pick a Key as a server's login in the server editor. Confirm Signatures " +
                                "applies to new connections.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }

    if (generating) {
        AddKeyDialog(
            title = "Generate a Key",
            confirmLabel = "Generate",
            onDismiss = { generating = false },
            onConfirm = { label, _, _, algorithm, requireBiometric, secureHardware ->
                runCatching {
                    if (secureHardware) {
                        withContext(NonCancellable) {
                            when (val result = withContext(Dispatchers.Default) { generateHardwareKey(label) }) {
                                is HardwareKeyResult.Created ->
                                    credentialVault.storeHardwareKey(result.alias, result.publicKeyLine, label)
                                HardwareKeyResult.NotInHardware -> {
                                    fallbackLabel = label
                                    fallbackOpen = true
                                }
                            }
                        }
                    } else {
                        val generated = withContext(Dispatchers.Default) { generateKeyPair(algorithm, label) }
                        credentialVault.storePrivateKey(
                            generated.privateKeyPem,
                            null,
                            generated.publicKeyLine,
                            label,
                            requireBiometric,
                            activity,
                        )
                    }
                }.exceptionOrNull()
            },
            algorithms = GeneratedKeyAlgorithm.entries,
        )
    }

    if (fallbackOpen) {
        AlertDialog(
            onDismissRequest = { fallbackOpen = false },
            title = { Text("No Secure Hardware") },
            text = {
                Text(
                    "This phone can't keep SSH Keys in Secure Hardware. " +
                        "Generate a normal Key, stored encrypted in Caret's Vault, instead?",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    fallbackOpen = false
                    scope.launch {
                        runCatching {
                            val generated = withContext(Dispatchers.Default) {
                                generateKeyPair(GeneratedKeyAlgorithm.ECDSA_P256, fallbackLabel)
                            }
                            credentialVault.storePrivateKey(
                                generated.privateKeyPem,
                                null,
                                generated.publicKeyLine,
                                fallbackLabel,
                                false,
                                activity,
                            )
                        }.onFailure { message = it.message ?: "Could not store the Key" }
                    }
                }) { Text("Generate") }
            },
            dismissButton = { TextButton(onClick = { fallbackOpen = false }) { Text("Cancel") } },
        )
    }

    if (importing) {
        AddKeyDialog(
            title = "Import a Key",
            confirmLabel = "Import",
            onDismiss = { importing = false },
            onConfirm = { label, pem, passphrase, _, requireBiometric, _ ->
                runCatching {
                    val publicKeyLine = withContext(Dispatchers.Default) { keyFormats.publicKeyLineOf(pem, passphrase, label) }
                    credentialVault.storePrivateKey(
                        pem,
                        passphrase,
                        publicKeyLine,
                        label,
                        requireBiometric,
                        activity,
                    )
                }.exceptionOrNull()
            },
            importing = true,
        )
    }

    residentKeys?.let { found ->
        ResidentKeysDialog(
            found = found,
            alreadySaved = keys.mapNotNull { it.publicKeyText?.let(::publicKeyIdentity) }.toSet(),
            onDismiss = { residentKeys = null },
            onImport = { picked ->
                residentKeys = null
                scope.launch {
                    val failures = picked.mapNotNull { key ->
                        runCatching {
                            credentialVault.storePrivateKey(
                                key.privateKeyText,
                                null,
                                key.publicKeyLine,
                                key.userName?.takeIf { it.isNotBlank() } ?: key.application,
                                false,
                                activity,
                            )
                        }.exceptionOrNull()
                    }
                    message = failures.firstOrNull()?.let { "Couldn't save a Key: ${it.message}" }
                }
            },
        )
    }

    keys.firstOrNull { it.id == renamingId }?.let { key ->
        var label by rememberSaveable(key.id) { mutableStateOf(key.label.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renamingId = null },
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
                    renamingId = null
                    scope.launch {
                        runCatching { credentialDao.setLabel(key.id, label.ifBlank { null }) }
                            .onFailure { message = "Couldn't rename ${credentialLabel(key)}." }
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renamingId = null }) { Text("Cancel") } },
        )
    }

    if (removingUnused) {
        // Fresh queries, not the observed lists - see HostDao.countHostsUsingCredential.
        val unused by produceState<List<CredentialEntity>?>(null) {
            val privateKeys = credentialDao.observeAll().first().filter { it.isSshKey() }
            value = unusedKeys(privateKeys, hostDao.observeAll().first())
        }
        val listed = unused
        AlertDialog(
            onDismissRequest = { removingUnused = false },
            title = { Text("Remove unused Keys?") },
            text = {
                Text(
                    when {
                        listed == null -> "Checking which Keys are unused…"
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
                        removingUnused = false
                        scope.launch {
                            val removable = unusedKeys(listed.orEmpty(), hostDao.observeAll().first())
                            val gainedUse = listed.orEmpty().size - removable.size
                            val failures = removable.mapNotNull { key ->
                                runCatching { deleteKey(key, credentialDao) }.exceptionOrNull()?.let { credentialLabel(key) to it }
                            }
                            message = listOfNotNull(
                                "Kept $gainedUse that gained a use since you looked.".takeIf { gainedUse > 0 },
                                failures.firstOrNull()?.let { (label, e) ->
                                    "Couldn't delete $label: ${e.message}" +
                                        if (failures.size > 1) " (and ${failures.size - 1} more)" else ""
                                },
                            ).joinToString(" ").ifEmpty { null }
                        }
                    },
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removingUnused = false }) { Text("Cancel") } },
        )
    }

    keys.firstOrNull { it.id == deletingId }?.let { key ->
        // A fresh query, not the observed list - see HostDao.countHostsUsingCredential.
        val forwardedBy by produceState<List<HostEntity>?>(null, key.id) {
            value = hostsForwardingKey(key.id, hostDao.observeAll().first())
        }
        AlertDialog(
            onDismissRequest = { deletingId = null },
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
                    deletingId = null
                    scope.launch {
                        // Re-checked against the database, not the observed host list: that list
                        // starts empty, so a tap in the first frames after this screen is composed
                        // would otherwise pass the block and hit the RESTRICT foreign key.
                        val inUse = hostDao.countHostsUsingCredential(key.id)
                        if (inUse > 0) {
                            message = keyDeleteBlockReason(
                                credentialLabel(key),
                                hosts.filter { it.credentialId == key.id },
                            ) ?: keyDeleteBlockReason(credentialLabel(key), inUse)
                            return@launch
                        }
                        runCatching { deleteKey(key, credentialDao) }.onFailure {
                            // Not named as an in-use failure: the check above already ruled that
                            // out, so whatever is left is something this code does not know.
                            message = "Couldn't delete ${credentialLabel(key)}: ${it.message ?: "unknown error"}"
                        }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deletingId = null }) { Text("Cancel") } },
        )
    }
}

private suspend fun setSignatureConfirmation(
    key: CredentialEntity,
    picked: SignatureConfirmation,
    activity: ComponentActivity,
    biometricGate: BiometricGate,
    credentialDao: CredentialDao,
): String? {
    val current = key.signatureConfirmation
    if (picked == current) return null
    val available = activity.getSystemService(BiometricManager::class.java).canAuthenticate(BIOMETRIC_STRONG)
    if (picked.confirms && available != BiometricManager.BIOMETRIC_SUCCESS) return "Set up a fingerprint first."
    val nothingToAsk = available == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED ||
        available == BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE
    // Fewer prompts, off or a longer period, is what someone holding an unlocked phone would want.
    if (picked.isLooserThan(current) && !nothingToAsk) {
        val title = if (picked.confirms) "Ask less often for ${credentialLabel(key)}?" else "Turn off confirmation for ${credentialLabel(key)}?"
        try {
            biometricGate.authenticate(activity, title)
        } catch (e: BiometricAuthException) {
            return if (e.isBiometricCancellation()) null else e.message
        }
    }
    return runCatching { credentialDao.setSignatureConfirmation(key.id, picked) }
        .exceptionOrNull()?.let { "Couldn't change ${credentialLabel(key)}." }
}

@Composable
private fun KeyCard(
    key: CredentialEntity,
    usage: String,
    hardwareLevels: Map<String, HardwareKeyLevel?>,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSignatureConfirmation: (SignatureConfirmation) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val fingerprint = remember(key.publicKeyText) { key.publicKeyText?.let(SshPublicKey::fromLine)?.sha256Fingerprint }
    val name = credentialLabel(key)
    val description = keyDescription(key, hardwareLevels = hardwareLevels)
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
            // A security key asks for its own touch on every signature.
            if (!key.isSecurityKey()) {
                // Explained once, under the list, instead of on every card.
                SettingsPicker(
                    title = "Confirm Signatures",
                    options = SignatureConfirmation.entries,
                    selected = key.signatureConfirmation,
                    labelOf = { it.label },
                    onSelect = onSignatureConfirmation,
                    modifier = Modifier.padding(end = 12.dp),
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

/**
 * Shared shell for generate and import. [onConfirm] returns the failure, or `null` on success,
 * and the dialog closes only on success.
 */
@Composable
private fun AddKeyDialog(
    title: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: suspend (
        label: String?,
        privateKey: String,
        passphrase: String?,
        algorithm: GeneratedKeyAlgorithm,
        requireBiometric: Boolean,
        secureHardware: Boolean,
    ) -> Throwable?,
    algorithms: List<GeneratedKeyAlgorithm> = emptyList(),
    importing: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var privateKey by remember { mutableStateOf("") }
    var pickError by remember { mutableStateOf<String?>(null) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    runCatching { readKeyText(context.contentResolver, uri) }
                        .onSuccess { privateKey = it; pickError = null }
                        .onFailure { pickError = it.message }
                }
            }
        }
    var label by rememberSaveable { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var algorithm by rememberSaveable { mutableStateOf(GeneratedKeyAlgorithm.ECDSA_P256) }
    var secureHardware by rememberSaveable { mutableStateOf(true) }
    var requireBiometric by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ecdsaPicked = algorithms.isNotEmpty() && algorithm == GeneratedKeyAlgorithm.ECDSA_P256
    val hardwareOn = ecdsaPicked && secureHardware

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                // Three short options: a segmented row, not a column of radios (CLAUDE.md).
                if (algorithms.isNotEmpty()) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        algorithms.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = algorithm == option,
                                onClick = {
                                    algorithm = option
                                    if (option == GeneratedKeyAlgorithm.ECDSA_P256) secureHardware = true
                                },
                                shape = SegmentedButtonDefaults.itemShape(index, algorithms.size),
                                icon = {},
                            ) { Text(option.label) }
                        }
                    }
                }
                if (importing) {
                    Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Pick Key file") }
                    Text(
                        KEY_FILE_FORMATS,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = privateKey,
                        onValueChange = { privateKey = it; pickError = null },
                        label = { Text("Or paste Private Key") },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("Passphrase (if encrypted)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentType = ContentType.Password },
                    )
                }
                if (ecdsaPicked) {
                    SettingsSwitch(
                        title = "Keep in Secure Hardware",
                        description = if (secureHardware) "Can't be exported or moved to another phone." else null,
                        checked = secureHardware,
                        onCheckedChange = { secureHardware = it },
                    )
                }
                if (!hardwareOn) {
                    SettingsSwitch(
                        title = "Require Biometric Unlock",
                        description = "Ask for a fingerprint before this Key is used.",
                        checked = requireBiometric,
                        onCheckedChange = { requireBiometric = it },
                    )
                }
                (error ?: pickError)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = (!importing || privateKey.isNotBlank()) && !busy,
                onClick = {
                    busy = true
                    scope.launch {
                        val failure = onConfirm(
                            label.ifBlank { null },
                            privateKey,
                            passphrase.ifBlank { null },
                            algorithm,
                            requireBiometric,
                            hardwareOn,
                        )
                        busy = false
                        if (failure == null) onDismiss() else error = if (importing) keyImportErrorMessage(failure) else failure.message ?: "Could not store the Key"
                    }
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Draws this [amount] higher and takes that much less height, so what follows moves up too. */
private fun Modifier.pullUp(amount: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = amount.roundToPx()
    layout(placeable.width, (placeable.height - shift).coerceAtLeast(0)) { placeable.place(0, -shift) }
}

/** The import hint, the same in Keys and the server editor. */
internal const val KEY_FILE_FORMATS = "OpenSSH (including -sk Keys from ssh-keygen), PEM/PKCS#8 or PuTTY .ppk."

/** The card's subtitle with its Key Type (`ssh-ed25519`, `ecdsa-sha2-nistp256`, `sk-…`) in mono, as machine text; the rest in sans. */
internal fun keySubtitle(text: String): AnnotatedString = buildAnnotatedString {
    text.split(" · ").forEachIndexed { i, part ->
        if (i > 0) append(" · ")
        if (KEY_TYPE.matches(part)) withStyle(SpanStyle(fontFamily = ChromeMonoFontFamily)) { append(part) } else append(part)
    }
}

private val KEY_TYPE = Regex("^(ssh|ecdsa|sk|rsa)-[A-Za-z0-9@.-]+$")
