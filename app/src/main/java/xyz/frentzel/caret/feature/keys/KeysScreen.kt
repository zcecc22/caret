package xyz.frentzel.caret.feature.keys

import android.content.ClipData
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.R
import xyz.frentzel.caret.core.crypto.BiometricAuthException
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.hasBiometric
import xyz.frentzel.caret.core.crypto.isBiometricCancellation
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.HardwareKeyResult
import xyz.frentzel.caret.ssh.fido.ResidentKey
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.fido.downloadResidentKeys
import xyz.frentzel.caret.ssh.generateHardwareKey
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.ssh.hardwareKeyProof
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.publicKeyLineOf
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.ChromeMonoFontFamily
import xyz.frentzel.caret.ui.design.EmptyState
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.ScreenScaffold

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
    onHistory: (fingerprint: String, label: String) -> Unit,
    onInstall: (keyId: Long?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current as ComponentActivity
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current

    val credentialsFlow = remember(credentialDao) { credentialDao.observeAll() }
    val hostsFlow = remember(hostDao) { hostDao.observeAll() }
    // Null until the database has answered, so a phone with Keys never flashes "No Keys yet".
    val credentials by credentialsFlow.collectAsState<List<CredentialEntity>, List<CredentialEntity>?>(initial = null)
    val keys = credentials.orEmpty().filter { it.isSshKey() }
    val hardware = rememberHardwareStates(keys)
    val hostsOrNull by hostsFlow.collectAsState<List<HostEntity>, List<HostEntity>?>(initial = null)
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
            // its own overflow, shown only while there is something in it.
            val unused = hostsOrNull != null && unusedKeys(keys, hosts).isNotEmpty()
            if (unused || hosts.isNotEmpty()) {
                Box {
                    IconButton(onClick = { moreMenuOpen = true }) {
                        Icon(painterResource(R.drawable.ic_sym_more_vert), contentDescription = "More Options")
                    }
                    DropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                        if (hosts.isNotEmpty()) DropdownMenuItem(
                            text = { Text("Install Keys from a URL") },
                            onClick = { moreMenuOpen = false; onInstall(null) },
                        )
                        if (unused) DropdownMenuItem(
                            text = { Text("Remove Unused Keys") },
                            onClick = { moreMenuOpen = false; removingUnused = true },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (credentials == null) {
                Unit
            } else if (keys.isEmpty()) {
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
                            hardware = hardware,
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
                                    activity.shareText(it)
                                }
                            },
                            onConfirmSignatures = { confirm ->
                                scope.launch {
                                    message = setConfirmSignatures(key, confirm, activity, biometricGate, credentialDao)
                                }
                            },
                            onRename = { message = null; renamingId = key.id },
                            onShareProof = {
                                scope.launch {
                                    val proof = withContext(Dispatchers.IO) {
                                        runCatching { hardwareKeyProof(key.keystoreAlias!!, key.publicKeyText!!) }.getOrNull()
                                    }
                                    if (proof == null) message = "Couldn't read the proof of ${credentialLabel(key)}." else activity.shareText(proof)
                                }
                            },
                            onInstall = { onInstall(key.id) },
                            onHistory = { onHistory(it, credentialLabel(key)) },
                            onDelete = {
                                val usedBy = hosts.filter { it.credentialId == key.id }
                                val blocked = keyDeleteBlockReason(credentialLabel(key), usedBy)
                                message = blocked
                                if (blocked == null) deletingId = key.id
                            },
                        )
                    }
                    item {
                        // Inset like a grouped section's footer, once for all the cards.
                        Text(
                            "Pick a Key as a server's login in the server editor. Confirm Signatures asks for " +
                                "your fingerprint before each one. A change applies to new connections.",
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
                            when (val result = withContext(Dispatchers.Default) { generateHardwareKey(label, needsFingerprint = requireBiometric) }) {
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
        RenameKeyDialog(key, credentialDao, scope, onMessage = { message = it }, onDismiss = { renamingId = null })
    }
    if (removingUnused) {
        RemoveUnusedKeysDialog(credentialDao, hostDao, scope, onMessage = { message = it }, onDismiss = { removingUnused = false })
    }
    keys.firstOrNull { it.id == deletingId }?.let { key ->
        DeleteKeyDialog(key, credentialDao, hostDao, scope, onMessage = { message = it }, onDismiss = { deletingId = null })
    }
}

private fun ComponentActivity.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    startActivity(Intent.createChooser(send, null))
}

private suspend fun setConfirmSignatures(
    key: CredentialEntity,
    confirm: Boolean,
    activity: ComponentActivity,
    biometricGate: BiometricGate,
    credentialDao: CredentialDao,
): String? {
    if (confirm && !activity.hasBiometric()) return "Set up a fingerprint first."
    // Off is what someone holding an unlocked phone would want.
    if (!confirm && activity.hasBiometric()) {
        try {
            biometricGate.authenticate(activity, "Turn off confirmation for ${credentialLabel(key)}?")
        } catch (e: BiometricAuthException) {
            return if (e.isBiometricCancellation()) null else e.message
        }
    }
    return runCatching { credentialDao.setConfirmEachSignature(key.id, confirm) }
        .exceptionOrNull()?.let { "Couldn't change ${credentialLabel(key)}." }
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
