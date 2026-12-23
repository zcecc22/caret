package xyz.frentzel.caret.feature.host

import xyz.frentzel.caret.ssh.port.KeyFormats
import android.content.ClipData
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.destructiveButtonColors
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.activity.ComponentActivity
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.GroupDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.feature.keys.keyDescription
import xyz.frentzel.caret.feature.keys.rememberHardwareLevels
import xyz.frentzel.caret.ssh.HardwareKeyLevel
import xyz.frentzel.caret.feature.home.nextGroupColor
import xyz.frentzel.caret.feature.settings.SettingsPicker
import xyz.frentzel.caret.feature.settings.SettingsSectionHeader
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.GeneratedKey
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.KeyEnrolment
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.ssh.certificateMatchesKey
import xyz.frentzel.caret.ssh.parsesAsCertificate
import xyz.frentzel.caret.ssh.publicKeyComment
import xyz.frentzel.caret.ssh.publicKeyLineOf
import xyz.frentzel.caret.ssh.readKeyText
import xyz.frentzel.caret.ssh.resolveProxyHops
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.CollapsibleSection
import xyz.frentzel.caret.ui.design.ColorSwatch
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.PickerRow
import xyz.frentzel.caret.ui.design.RadioRow
import xyz.frentzel.caret.ui.design.rememberFormState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class AuthKind { PASSWORD, STORED_KEY, IMPORT_KEY, GENERATE_KEY, KEYBOARD_INTERACTIVE }

/**
 * Add or edit a host. Editing seals a fresh credential and repoints the host at it; the previous
 * credential row is left orphaned rather than chased down and deleted. [AuthKind.STORED_KEY] is the
 * exception: it points the host at a key from the Keys screen and seals nothing, and switching away
 * from it never touches that row.
 *
 * [originalAuthKind] seeds the radio selection from the stored CredentialType. Without it the
 * screen always opened on `AuthKind.PASSWORD`, which left Save disabled for any non-password host
 * until a secret was re-entered. A private key with a sealed secret shows as "Stored key", since
 * every such key is on the Keys screen; one without (see `CredentialVault.hasSealedSecret`) shows
 * as "Import key" so its key can be entered.
 *
 * [keepExistingCredential] lets Save succeed without re-pasting a key or retyping an untouched
 * password. Resealing a private key would seal an empty one, since the decrypted material is never
 * held here. It does not apply to a credential with nothing sealed at all, or Save would quietly
 * keep a row that cannot connect.
 *
 * The state keying matters. `hostDao.observeAll()` is a database `Flow`, so [existing] is `null` on the
 * first composition even when editing a saved host, and an unkeyed `remember {}` latches that null
 * forever - the form opens blank. That shipped twice. Every `existing`-derived value below is keyed
 * on `existing?.id` and declared in this composable's own scope, not inside a section's lambda,
 * whose content leaves composition when collapsed.
 */
@Composable
fun AddEditHostScreen(
    existing: HostEntity?,
    hostDao: HostDao,
    credentialVault: CredentialVault,
    keyFormats: KeyFormats,
    credentialDao: CredentialDao,
    keyEnrolment: KeyEnrolment,
    groupDao: GroupDao,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current as ComponentActivity
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current

    // Keyed on existing?.id, never plain remember - see this screen's doc.
    var label by rememberFormState(existing?.id) { existing?.label.orEmpty() }
    var hostname by rememberFormState(existing?.id) { existing?.hostname.orEmpty() }
    var port by rememberFormState(existing?.id) { (existing?.port ?: 22).toString() }
    var username by rememberFormState(existing?.id) { existing?.username.orEmpty() }
    var requireBiometric by rememberFormState(existing?.id) { false }
    var agentForwarding by rememberFormState(existing?.id) { existing?.agentForwarding ?: false }
    var allowLegacyAlgorithms by rememberFormState(existing?.id) { existing?.allowLegacyAlgorithms ?: false }
    var agentKeyIds by rememberFormState(existing?.id) {
        existing?.agentKeyIds ?: emptyList()
    }
    val storedKeysOrNull by credentialDao.observeAll().collectAsState<List<CredentialEntity>, List<CredentialEntity>?>(initial = null)
    val storedKeys = storedKeysOrNull.orEmpty()
    val hardwareLevels = rememberHardwareLevels(storedKeys)
    var storedKeyId by rememberFormState<Long?>(existing?.id) { null }
    // Null means "connect directly". Cycle prevention stops at excluding this host itself: a
    // multi-hop cycle can only be seen by walking the whole chain, which resolveProxyChain already
    // does at connect time with a clear error.
    var proxyJumpHostId by rememberFormState(existing?.id) { existing?.proxyJumpHostId }
    val allHosts by hostDao.observeAll().collectAsState(initial = emptyList())
    var groupId by rememberFormState(existing?.id) { existing?.groupId }
    var color by rememberFormState(existing?.id) { existing?.color }
    var newGroupDialog by rememberFormState(existing?.id) { false }
    val groups by groupDao.observeAll().collectAsState(initial = emptyList())

    var authKind by rememberSaveable { mutableStateOf(AuthKind.PASSWORD) }
    var originalAuthKind by rememberSaveable { mutableStateOf<AuthKind?>(null) }
    // A recreated screen keeps what the user picked rather than re-seeding it from the vault.
    var describedCredentialId by rememberSaveable { mutableStateOf<Long?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    var password by remember { mutableStateOf("") }

    var importedPem by remember { mutableStateOf("") }
    var importedPassphrase by remember { mutableStateOf("") }
    var parsedPublicKey by remember { mutableStateOf<String?>(null) }
    // The label only sets the comment, so it is applied here rather than re-parsing on every
    // keystroke in the Label field.
    val importedPublicKeyPreview = parsedPublicKey?.let { withPublicKeyComment(it, hostKeyLabel(label)) }
    var importedKeyError by remember { mutableStateOf<String?>(null) }

    fun parseImportedKey() =
        runCatching { keyFormats.publicKeyLineOf(importedPem, importedPassphrase.ifBlank { null }) }

    fun showParsedKey(result: Result<String>) {
        parsedPublicKey = result.getOrNull()
        importedKeyError = result.exceptionOrNull()?.let { it.message ?: "Could not parse Key" }
    }

    // Save needs the parsed public line, so parse as the key is entered rather than behind a
    // button nobody knew was required. Debounced: an encrypted key's KDF is slow.
    LaunchedEffect(importedPem, importedPassphrase) {
        parsedPublicKey = null
        importedKeyError = null
        if (importedPem.isBlank()) return@LaunchedEffect
        delay(300)
        showParsedKey(withContext(Dispatchers.Default) { parseImportedKey() })
    }
    // Seeded from the stored credential's own certificate when editing (see the LaunchedEffect
    // below); certificateTouched tracks whether the user actually picked or cleared one this
    // session, so save() knows whether to write it back at all.
    var importedCertificate by rememberFormState<String?>(existing?.id) { null }
    var certificateTouched by rememberFormState(existing?.id) { false }
    var certificateError by remember { mutableStateOf<String?>(null) }
    var certificateNote by remember { mutableStateOf<String?>(null) }
    var certificateDropped by remember { mutableStateOf(false) }
    // The stored key's own public line, for the ed25519 certificate note when editing without
    // having re-typed the key (so importedPublicKeyPreview is still empty).
    var existingPublicKeyText by rememberFormState<String?>(existing?.id) { null }

    var generatedKey by remember { mutableStateOf<GeneratedKey?>(null) }
    var generatingKey by remember { mutableStateOf(false) }
    var generateAlgorithm by rememberSaveable { mutableStateOf(GeneratedKeyAlgorithm.ED25519) }

    // A credential can lack its sealed secret (a damaged or hand-edited database), and this is the
    // screen that fills one in. Assumed present until described, so an existing host never flashes
    // the notice below.
    var storedSecretPresent by rememberFormState(existing?.id) { true }

    LaunchedEffect(existing?.credentialId) {
        val credentialId = existing?.credentialId ?: return@LaunchedEffect
        if (credentialId == describedCredentialId) return@LaunchedEffect
        val summary = credentialVault.describe(credentialId) ?: return@LaunchedEffect
        val kind =
            when (summary.type) {
                CredentialType.PASSWORD -> AuthKind.PASSWORD
                CredentialType.PRIVATE_KEY ->
                    if (summary.hasStoredSecret) AuthKind.STORED_KEY else AuthKind.IMPORT_KEY
                CredentialType.KEYBOARD_INTERACTIVE -> AuthKind.KEYBOARD_INTERACTIVE
                CredentialType.HARDWARE_KEY -> AuthKind.STORED_KEY
            }
        if (kind == AuthKind.STORED_KEY) storedKeyId = credentialId
        authKind = kind
        originalAuthKind = kind
        storedSecretPresent = summary.hasStoredSecret
        requireBiometric = summary.requireBiometric
        importedCertificate = summary.certificate
        existingPublicKeyText = summary.publicKeyText
        describedCredentialId = credentialId
    }

    // Editing, radio still on the stored credential's auth kind, nothing typed that would replace
    // it - and something actually stored to keep.
    val keepExistingCredential =
        existing != null && authKind == originalAuthKind && storedSecretPresent &&
                when (authKind) {
                    AuthKind.PASSWORD -> password.isEmpty()
                    AuthKind.STORED_KEY -> false
                    AuthKind.IMPORT_KEY -> importedPem.isBlank()
                    AuthKind.GENERATE_KEY -> generatedKey == null
                    AuthKind.KEYBOARD_INTERACTIVE -> true
                }

    // The certificate state is shared by the import and stored-key forms, so a form switch or a
    // different stored key must not inherit what was picked for the other.
    fun resetCertificate(certificate: String?) {
        // Sticky: picking a stored key resets again with nothing touched, which must not hide the notice.
        if (certificateTouched && importedCertificate != null) certificateDropped = true
        importedCertificate = certificate
        certificateTouched = false
        certificateError = null
        certificateNote = null
    }

    // A rotated key must not silently carry over a certificate picked for the old one.
    fun setImportedPem(pem: String) {
        importedPem = pem
        certificateDropped = false
        if (!certificateTouched) importedCertificate = null
    }

    val pickDocument =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    runCatching { readKeyText(activity.contentResolver, uri) }
                        .onSuccess { setImportedPem(it) }
                        .onFailure { error = it.message }
                }
            }
        }

    val pickCertificate =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val pickedFor = authKind
            val pickedKeyId = storedKeyId
            fun stale() = authKind != pickedFor || storedKeyId != pickedKeyId
            scope.launch {
                certificateNote = null
                certificateDropped = false
                val text = runCatching { readKeyText(activity.contentResolver, uri) }
                    .onFailure { certificateError = it.message ?: "Could not read that file" }
                    .getOrNull() ?: return@launch
                if (stale()) return@launch

                when {
                    // The certificate names the key it certifies, so it is checked against the
                    // imported key's public half. A key that doesn't parse yet falls back to a
                    // standalone parse, matched for real at connect time.
                    importedPem.isNotBlank() && authKind != AuthKind.STORED_KEY -> {
                        val matches = runCatching {
                            certificateMatchesKey(text, keyFormats.publicKeyLineOf(importedPem, importedPassphrase.ifBlank { null }))
                        }.getOrDefault(false)
                        if (matches || parsesAsCertificate(text)) {
                            importedCertificate = text.trim(); certificateTouched = true; certificateError = null
                        } else {
                            certificateError = "Not an OpenSSH Certificate"
                        }
                    }

                    // Editing, key unchanged: decrypt the stored PEM to validate against it. A
                    // biometric-gated key that can't be unsealed right now falls back to a standalone
                    // parse - the certificate/key match is then only checked for real at connect time.
                    keepExistingCredential || (authKind == AuthKind.STORED_KEY && storedKeyId != null) -> {
                        val keyId = (if (pickedFor == AuthKind.STORED_KEY) pickedKeyId else existing?.credentialId)
                            ?: return@launch
                        val authMethod =
                            runCatching { credentialVault.resolve(keyId, activity) }
                                .getOrNull() as? AuthMethod.PrivateKey
                        if (stale()) return@launch
                        val matches = authMethod != null && runCatching {
                            certificateMatchesKey(text, keyFormats.publicKeyLineOf(authMethod.privateKeyPem, authMethod.passphrase))
                        }.getOrDefault(false)
                        if (matches) {
                            importedCertificate = text.trim(); certificateTouched = true; certificateError = null
                        } else if (parsesAsCertificate(text)) {
                            importedCertificate = text.trim(); certificateTouched = true; certificateError = null
                            certificateNote = "Could not confirm this Certificate matches the stored Key: the match is checked at connect."
                        } else {
                            certificateError = "Not an OpenSSH Certificate"
                        }
                    }

                    else -> certificateError = "Load the Private Key first."
                }
            }
        }

    val loginKeys = storedKeys.filter {
        (it.type == CredentialType.PRIVATE_KEY.name && it.secretCiphertext != null) ||
                (it.type == CredentialType.HARDWARE_KEY.name && it.keystoreAlias != null)
    }

    @Composable
    fun CertificateControls(publicKeyLine: String?) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = { pickCertificate.launch(arrayOf("*/*")) }) {
                Text("Certificate (optional)")
            }
            if (importedCertificate != null) {
                TextButton(onClick = {
                    importedCertificate = null
                    certificateTouched = true
                    certificateError = null
                    certificateNote = null
                    certificateDropped = false
                }) {
                    Text("Clear")
                }
            }
        }
        certificateError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        certificateNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        if (certificateDropped) {
            Text("Certificate cleared: it belonged to the previous Key.", style = MaterialTheme.typography.bodySmall)
        }
        if (importedCertificate != null) {
            Text("Certificate loaded, offered instead of the bare Key.", style = MaterialTheme.typography.bodySmall)
        }
    }

    // A save in flight: a second tap on Save would otherwise insert the new host twice.
    var saving by remember { mutableStateOf(false) }

    fun canSave(): Boolean =
        !saving && hostname.isNotBlank() && username.isNotBlank() && validPort(port) != null &&
                (keepExistingCredential ||
                        when (authKind) {
                            AuthKind.PASSWORD -> password.isNotEmpty()
                            AuthKind.STORED_KEY -> loginKeys.any { it.id == storedKeyId }
                            AuthKind.IMPORT_KEY -> importedPublicKeyPreview != null
                            AuthKind.GENERATE_KEY -> generatedKey != null
                            AuthKind.KEYBOARD_INTERACTIVE -> true
                        })

    fun save() {
        val portInt = validPort(port) ?: return
        if (saving) return
        saving = true
        scope.launch {
            try {
                val plan = planCredentialSave(
                    authKind = authKind,
                    storedKeyId = storedKeyId,
                    keepExistingCredential = keepExistingCredential,
                    certificateTouched = certificateTouched,
                    existingCredentialId = existing?.credentialId,
                ) ?: return@launch
                plan.certificateTargetId?.let { credentialVault.setCertificate(it, importedCertificate) }
                val credentialId =
                    when (val choice = plan.credential) {
                        is CredentialChoice.Existing -> choice.id
                        is CredentialChoice.Stored -> choice.id
                        CredentialChoice.SealNew ->
                            when (authKind) {
                                AuthKind.PASSWORD -> credentialVault.storePassword(
                                    password,
                                    label.ifBlank { null },
                                    requireBiometric,
                                    activity
                                )

                                AuthKind.IMPORT_KEY ->
                                    credentialVault.storePrivateKey(
                                        importedPem,
                                        importedPassphrase.ifBlank { null },
                                        importedPublicKeyPreview ?: return@launch,
                                        hostKeyLabel(label),
                                        requireBiometric,
                                        activity,
                                        importedCertificate,
                                    )

                                AuthKind.GENERATE_KEY -> {
                                    val key = generatedKey ?: return@launch
                                    credentialVault.storePrivateKey(
                                        key.privateKeyPem,
                                        null,
                                        key.publicKeyLine,
                                        hostKeyLabel(label),
                                        requireBiometric,
                                        activity
                                    )
                                }

                                AuthKind.KEYBOARD_INTERACTIVE -> credentialVault.storeKeyboardInteractive(
                                    label.ifBlank { null })

                                AuthKind.STORED_KEY -> return@launch
                            }
                    }
                val now = System.currentTimeMillis()
                // A space pasted or autocompleted at either end would make the host unreachable.
                val hostname = hostname.trim()
                val username = username.trim()
                if (existing == null) {
                    hostDao.insert(
                        HostEntity(
                            label = label.ifBlank { null },
                            hostname = hostname,
                            port = portInt,
                            username = username,
                            credentialId = credentialId,
                            lastConnectedAt = null,
                            createdAt = now,
                            proxyJumpHostId = proxyJumpHostId,
                            groupId = groupId,
                            color = color,
                            agentForwarding = agentForwarding,
                            agentKeyIds = agentKeyIds,
                            allowLegacyAlgorithms = allowLegacyAlgorithms,
                        ),
                    )
                } else {
                    hostDao.update(
                        existing.copy(
                            label = label.ifBlank { null },
                            hostname = hostname,
                            port = portInt,
                            username = username,
                            credentialId = credentialId,
                            proxyJumpHostId = proxyJumpHostId,
                            groupId = groupId,
                            color = color,
                            agentForwarding = agentForwarding,
                            agentKeyIds = agentKeyIds,
                            allowLegacyAlgorithms = allowLegacyAlgorithms,
                        ),
                    )
                    if (existing.credentialId != credentialId) {
                        deleteCredentialIfOrphaned(existing.credentialId, existing.id, hostDao, credentialDao)
                    }
                }
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Failed to save server"
            } finally {
                saving = false
            }
        }
    }

    if (newGroupDialog) {
        var name by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newGroupDialog = false },
            title = { Text("New group") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        val typed = name.trim()
                        scope.launch {
                            groupId = groupDao.insert(GroupEntity(name = typed, color = nextGroupColor(groups)))
                            newGroupDialog = false
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { newGroupDialog = false }) { Text("Cancel") } },
        )
    }

    fun hasUnsavedChanges(): Boolean =
        existing.formFields() != HostFormFields(
            label = label,
            hostname = hostname,
            port = port,
            username = username,
            groupId = groupId,
            color = color,
            agentForwarding = agentForwarding,
            agentKeyIds = agentKeyIds.toSet(),
            proxyJumpHostId = proxyJumpHostId,
            allowLegacyAlgorithms = allowLegacyAlgorithms,
        ) || password.isNotEmpty() || importedPem.isNotBlank() || generatedKey != null ||
                certificateTouched || authKind != (originalAuthKind ?: AuthKind.PASSWORD) ||
                (authKind == AuthKind.STORED_KEY && storedKeyId != existing?.credentialId)

    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    fun leave() {
        if (hasUnsavedChanges()) confirmDiscard = true else onDone()
    }
    BackHandler { leave() }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Your changes to this server haven't been saved.") },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = { confirmDiscard = false; onDone() }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
        )
    }

    ScreenScaffold(
        title = if (existing == null) "Add server" else "Edit server",
        onBack = ::leave,
        modifier = modifier,
        // Save in the bar, always in reach on a long form; back is Cancel, with the unsaved-changes check.
        actions = { TextButton(onClick = ::save, enabled = canSave()) { Text("Save") } },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalReadableInset.current)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // At the top, not by a bottom Save button: Save is in the bar, so this is where it's seen.
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)

                SettingsSectionHeader("Server", first = true)
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label (optional)") },
                    modifier = Modifier.fillMaxWidth()
                )
                val group = groups.firstOrNull { it.id == groupId }
                PickerRow(
                    title = "Group",
                    modifier = Modifier.padding(horizontal = 16.dp),
                    value = {
                        if (group == null) DimText("No group") else GroupChoice(group)
                    },
                ) { dismiss ->
                    DropdownMenuItem(
                        text = { Text("No group") },
                        onClick = { groupId = null; dismiss() },
                    )
                    groups.forEach { candidate ->
                        DropdownMenuItem(
                            text = { GroupChoice(candidate) },
                            onClick = { groupId = candidate.id; dismiss() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("+ New group") },
                        onClick = { newGroupDialog = true; dismiss() },
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = hostname,
                        onValueChange = { hostname = it },
                        label = { Text("Hostname") },
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false,
                            ),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        label = { Text("Port") },
                        isError = port.isNotEmpty() && validPort(port) == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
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

                SettingsSectionHeader("Authentication")
                if (!storedSecretPresent) {
                    Text(
                        "This host has no saved Password or Key. Enter one below before connecting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column {
                    SettingsPicker(
                        title = "Sign in with",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        options = AuthKind.entries.filter {
                            it != AuthKind.STORED_KEY || storedKeysOrNull == null ||
                                    loginKeys.isNotEmpty() || authKind == AuthKind.STORED_KEY
                        },
                        selected = authKind,
                        labelOf = { it.label() },
                        onSelect = {
                            val leavingStoredKey = authKind == AuthKind.STORED_KEY
                            authKind = it
                            if (it == AuthKind.STORED_KEY) {
                                resetCertificate(loginKeys.firstOrNull { key -> key.id == storedKeyId }?.certificate)
                            } else if (leavingStoredKey) {
                                resetCertificate(null)
                            }
                        },
                    )
                }

                when (authKind) {
                    AuthKind.STORED_KEY -> {
                        if (storedKeysOrNull != null && loginKeys.isEmpty()) {
                            DimText(
                                if (storedKeys.any { it.isSshKey() }) {
                                    "No Keys that can sign in yet. Pick Import Key or Generate Key instead."
                                } else {
                                    "No Keys yet. Pick Import Key or Generate Key instead."
                                },
                            )
                        }
                        loginKeys.forEach { key ->
                            RadioRow(
                                selected = key.id == storedKeyId,
                                onClick = {
                                    if (storedKeyId != key.id) resetCertificate(key.certificate)
                                    storedKeyId = key.id
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { KeyChoice(key, hardwareLevels = hardwareLevels) }
                        }
                        loginKeys.firstOrNull { it.id == storedKeyId }?.let { key ->
                            if (key.type == CredentialType.PRIVATE_KEY.name) {
                                CertificateControls(key.publicKeyText)
                                DimText("A Certificate belongs to the Key, so this applies to every host that uses it.")
                            }
                        }
                    }

                    AuthKind.PASSWORD ->
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("Password") },
                            supportingText = if (existing != null && originalAuthKind == AuthKind.PASSWORD && storedSecretPresent) {
                                { Text("Leave blank to keep the saved Password") }
                            } else null,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentType = ContentType.Password },
                        )

                    AuthKind.IMPORT_KEY -> {
                        Button(onClick = { pickDocument.launch(arrayOf("*/*")) }) { Text("Pick Key file") }
                        // PuTTY .ppk has always worked - sshj registers PuTTYKeyFile and the picker takes
                        // any MIME type - but nothing said so, and users asked for a feature already there.
                        // Ed25519 .ppk is the one exception, refused with its own message.
                        Text(
                            "OpenSSH, PEM/PKCS#8 or PuTTY .ppk.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = importedPem,
                            onValueChange = { setImportedPem(it) },
                            label = { Text("Or paste Private Key") },
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                        )
                        OutlinedTextField(
                            value = importedPassphrase,
                            onValueChange = { importedPassphrase = it },
                            label = { Text("Passphrase (if encrypted)") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentType = ContentType.Password },
                        )
                        importedKeyError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Button(
                            // Off the main thread: an encrypted key's KDF can take seconds.
                            onClick = { scope.launch { showParsedKey(withContext(Dispatchers.Default) { parseImportedKey() }) } },
                            enabled = importedPem.isNotBlank(),
                        ) { Text("Validate Key") }
                        // The parsed key line is machine truth; the "Parsed:" label in front of it is
                        // prose.
                        importedPublicKeyPreview?.let {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text("Parsed:", style = MaterialTheme.typography.bodySmall)
                                MachineText(it, style = MaterialTheme.typography.bodySmall)
                            }
                        }

                        CertificateControls(importedPublicKeyPreview ?: existingPublicKeyText)
                    }

                    AuthKind.GENERATE_KEY -> {
                        PickerRow(
                            title = "Algorithm",
                            modifier = Modifier.padding(horizontal = 16.dp),
                            value = { DimText(generateAlgorithm.label) },
                        ) { dismiss ->
                            GeneratedKeyAlgorithm.entries.forEach { algorithm ->
                                DropdownMenuItem(
                                    text = { Text(algorithm.label) },
                                    onClick = { generateAlgorithm = algorithm; dismiss() },
                                )
                            }
                        }
                        Button(
                            enabled = !generatingKey,
                            onClick = {
                                val algorithm = generateAlgorithm
                                val keyLabel = hostKeyLabel(label)
                                generatingKey = true
                                // RSA 3072 takes long enough on a phone to freeze the screen on Main.
                                scope.launch {
                                    try {
                                        generatedKey = withContext(Dispatchers.Default) { generateKeyPair(algorithm, keyLabel) }
                                    } finally {
                                        generatingKey = false
                                    }
                                }
                            },
                        ) { Text(if (generatedKey == null) "Generate Key" else "Generate another") }
                        generatedKey?.let { key ->
                            Text(
                                "Next, add this Public Key to ~/.ssh/authorized_keys on the server, then save:",
                                style = MaterialTheme.typography.bodySmall
                            )
                            MachineText(key.publicKeyLine, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipEntry(
                                            ClipData.newPlainText("Public Key", key.publicKeyLine)
                                        )
                                    )
                                }
                            }) {
                                Text("Copy Public Key")
                            }
                        }
                    }

                    AuthKind.KEYBOARD_INTERACTIVE ->
                        Text(
                            "The server will prompt for whatever it needs (Password, TOTP code, …) when connecting.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                }

                if (authKind != AuthKind.KEYBOARD_INTERACTIVE && authKind != AuthKind.STORED_KEY) {
                    SettingsSwitch(
                        title = "Require Biometric Unlock",
                        modifier = Modifier.padding(horizontal = 16.dp),
                        description =
                            if (keepExistingCredential) {
                                "Enter the Password or Key again to change this."
                            } else {
                                "Ask for a fingerprint before this Credential is used."
                            },
                        checked = requireBiometric,
                        onCheckedChange = { requireBiometric = it },
                        enabled = !keepExistingCredential,
                    )
                }

                // Every var read below is `remember`'d above this call, not inside it: state has to
                // survive collapse and expand. See this file's doc.
                CollapsibleSection("Connection") {
                    // Excludes this host itself - an immediate one-host cycle is the only case cheap to
                    // rule out.
                    val jumpHost = allHosts.firstOrNull { it.id == proxyJumpHostId }
                    PickerRow(
                        title = "Jump Host (ProxyJump)",
                        value = {
                            if (jumpHost == null) DimText("Connect directly") else HostChoice(jumpHost)
                        },
                    ) { dismiss ->
                        DropdownMenuItem(
                            text = { Text("Connect directly") },
                            onClick = { proxyJumpHostId = null; dismiss() },
                        )
                        allHosts.filter { it.id != existing?.id }.forEach { candidate ->
                            DropdownMenuItem(
                                text = { HostChoice(candidate) },
                                onClick = { proxyJumpHostId = candidate.id; dismiss() },
                            )
                        }
                    }
                    Text(
                        "Connects through another saved server first. If that server has its own jump " +
                                "server, the hops chain.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    SettingsSwitch(
                        title = "Agent Forwarding",
                        description = "The Keys picked below are forwarded every time you connect, until you " +
                                "close the session; the session shows AGENT while they are. Anything on the host " +
                                "running as you, and root, can use them while you're connected.",
                        checked = agentForwarding,
                        onCheckedChange = { agentForwarding = it },
                    )
                    if (agentForwarding) {
                        val privateKeys = storedKeys.filter { it.isSshKey() }
                        Text("Keys to forward", style = MaterialTheme.typography.labelLarge)
                        privateKeys.forEach { key ->
                            val picked = key.id in agentKeyIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp)
                                    .toggleable(
                                        value = picked,
                                        role = Role.Checkbox,
                                        onValueChange = { agentKeyIds = if (it) agentKeyIds + key.id else agentKeyIds - key.id },
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(checked = picked, onCheckedChange = null)
                                KeyChoice(key, forwarded = true, hardwareLevels = hardwareLevels)
                            }
                        }
                        if (storedKeysOrNull != null) {
                            if (privateKeys.isEmpty()) {
                                DimText("No Keys yet. Add one in Keys, from the Key icon on Servers; until then nothing will be forwarded.")
                            } else if (privateKeys.none { it.id in agentKeyIds }) {
                                DimText("No Keys selected: nothing will be forwarded.")
                            }
                        }
                    }

                    SettingsSwitch(
                        title = "Allow Legacy Algorithms",
                        description = "For old servers and network gear. Adds weaker Key Exchanges, ciphers " +
                                "and MACs; a server that offers post-quantum ones still gets those.",
                        checked = allowLegacyAlgorithms,
                        onCheckedChange = { allowLegacyAlgorithms = it },
                    )
                }

                CollapsibleSection("Appearance") {
                    Text("Colour", style = MaterialTheme.typography.labelLarge)
                    // Nine swatches: two even rows (5 + 4), not a row of seven and two stragglers.
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        maxItemsInEachRow = 5,
                    ) {
                        ColorSwatch(
                            argb = null,
                            description = "No colour",
                            selected = color == null,
                            onClick = { color = null },
                        )
                        GroupEntity.SWATCHES.forEachIndexed { i, swatch ->
                            ColorSwatch(
                                argb = swatch,
                                description = GroupEntity.SWATCH_NAMES.getOrElse(i) { "Colour ${i + 1}" },
                                selected = color == swatch,
                                onClick = { color = swatch },
                            )
                        }
                    }
                    DimText("Marks this server in the list. Blank follows its group's colour.")
                }

                if (existing != null) {
                    CollapsibleSection("Key Enrolment") {
                        KeyEnrolmentSection(
                            host = existing,
                            credentialVault = credentialVault,
                            hostDao = hostDao,
                            keyEnrolment = keyEnrolment,
                            credentialDao = credentialDao,
                            activity = activity
                        )
                    }
                } else {
                    DimText("Key Enrolment appears here once the server is saved.")
                }

            }
        }
    }
}

private data class HostFormFields(
    val label: String,
    val hostname: String,
    val port: String,
    val username: String,
    val groupId: Long?,
    val color: Int?,
    val agentForwarding: Boolean,
    val agentKeyIds: Set<Long>,
    val proxyJumpHostId: Long?,
    val allowLegacyAlgorithms: Boolean,
)

private fun HostEntity?.formFields() = HostFormFields(
    label = this?.label.orEmpty(),
    hostname = this?.hostname.orEmpty(),
    port = (this?.port ?: 22).toString(),
    username = this?.username.orEmpty(),
    groupId = this?.groupId,
    color = this?.color,
    agentForwarding = this?.agentForwarding ?: false,
    agentKeyIds = this?.agentKeyIds?.toSet().orEmpty(),
    proxyJumpHostId = this?.proxyJumpHostId,
    allowLegacyAlgorithms = this?.allowLegacyAlgorithms ?: false,
)

/** Swaps the comment, which may itself contain spaces, after an OpenSSH line's type and key. */
internal fun withPublicKeyComment(line: String, label: String?): String =
    line.split(' ', limit = 3).take(2).joinToString(" ") + " " + publicKeyComment(label)

internal fun hostKeyLabel(hostLabel: String?): String? =
    hostLabel?.takeIf { it.isNotBlank() }?.let { "$it key" }

@Composable
private fun KeyChoice(key: CredentialEntity, hardwareLevels: Map<String, HardwareKeyLevel?>, forwarded: Boolean = false) {
    Column(modifier = Modifier.padding(start = 8.dp)) {
        Text(credentialLabel(key), style = MaterialTheme.typography.titleSmall)
        Text(
            keyDescription(key, forwarded, hardwareLevels),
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
private fun DimText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun GroupChoice(group: GroupEntity) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(Color(group.color)))
        Text(group.name)
    }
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

private fun AuthKind.label(): String =
    when (this) {
        AuthKind.PASSWORD -> "Password"
        AuthKind.STORED_KEY -> "Saved Key"
        AuthKind.IMPORT_KEY -> "Import a Key"
        AuthKind.GENERATE_KEY -> "Generate a Key"
        AuthKind.KEYBOARD_INTERACTIVE -> "Keyboard-interactive"
    }

/** The TCP port range; 0 and anything above 65535 would only fail later, at connect. */
internal fun validPort(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..65535 }
