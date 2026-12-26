package xyz.frentzel.caret.feature.host

import android.content.ClipData
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.isSshKey
import xyz.frentzel.caret.feature.keys.KEY_FILE_FORMATS
import xyz.frentzel.caret.feature.keys.rememberHardwareStates
import xyz.frentzel.caret.feature.settings.SettingsPicker
import xyz.frentzel.caret.feature.settings.SettingsSectionHeader
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.readKeyText
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.ui.design.PickerRow
import xyz.frentzel.caret.ui.design.RadioRow
import xyz.frentzel.caret.ui.design.SecureWindow

/** How the server signs in: the picker, then the chosen method's own fields. */
@Composable
internal fun SignInFields(
    form: HostEditorState,
    storedKeys: List<CredentialEntity>?,
    loginKeys: List<CredentialEntity>,
    keyFormats: KeyFormats,
    credentialVault: CredentialVault,
    activity: ComponentActivity,
) {
    SecureWindow()
    SettingsSectionHeader("Authentication")
    if (!form.storedSecretPresent) DimText("This server has no saved Password or Key. Enter one below before connecting.")
    SettingsPicker(
        title = "Sign in with",
        modifier = Modifier.padding(horizontal = 16.dp),
        options = AuthKind.entries.filter {
            it != AuthKind.STORED_KEY || storedKeys == null || loginKeys.isNotEmpty() || form.authKind == AuthKind.STORED_KEY
        },
        selected = form.authKind,
        labelOf = { it.label() },
        onSelect = { kind -> form.pickAuthKind(kind, loginKeys.firstOrNull { it.id == form.storedKeyId }?.certificate) },
    )

    when (form.authKind) {
        AuthKind.STORED_KEY -> StoredKeyFields(form, storedKeys, loginKeys, activity)
        AuthKind.PASSWORD -> OutlinedTextField(
            value = form.password,
            onValueChange = { form.password = it },
            label = { Text("Password") },
            supportingText = if (form.originalAuthKind == AuthKind.PASSWORD && form.storedSecretPresent) {
                { Text("Leave blank to keep the saved Password") }
            } else null,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            singleLine = true,
            modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
        )
        AuthKind.IMPORT_KEY -> ImportKeyFields(form, keyFormats, activity)
        AuthKind.GENERATE_KEY -> GenerateKeyFields(form, credentialVault, activity)
        AuthKind.KEYBOARD_INTERACTIVE ->
            DimText("The server will prompt for whatever it needs (Password, TOTP code, …) when connecting.")
    }

    if (form.authKind != AuthKind.KEYBOARD_INTERACTIVE && form.authKind != AuthKind.STORED_KEY) {
        SettingsSwitch(
            title = "Require Biometric Unlock",
            modifier = Modifier.padding(horizontal = 16.dp),
            description =
                if (form.keepExistingCredential) "Enter the Password or Key again to change this."
                else "Ask for a fingerprint before this Credential is used.",
            checked = form.requireBiometric,
            onCheckedChange = { form.requireBiometric = it },
            enabled = !form.keepExistingCredential,
        )
    }
}

@Composable
private fun StoredKeyFields(
    form: HostEditorState,
    storedKeys: List<CredentialEntity>?,
    loginKeys: List<CredentialEntity>,
    activity: ComponentActivity,
) {
    val hardware = rememberHardwareStates(loginKeys)
    if (storedKeys != null && loginKeys.isEmpty()) {
        val none = if (storedKeys.any { it.isSshKey() }) "No Keys that can sign in yet." else "No Keys yet."
        DimText("$none Pick Import a Key or Generate a Key instead.")
    }
    loginKeys.forEach { key ->
        RadioRow(
            selected = key.id == form.storedKeyId,
            onClick = { form.pickStoredKey(key.id, key.certificate) },
            modifier = Modifier.fillMaxWidth(),
        ) { KeyChoice(key, hardware = hardware) }
    }
    val picked = loginKeys.firstOrNull { it.id == form.storedKeyId }
    if (picked?.type == CredentialType.PRIVATE_KEY.name) {
        CertificateFields(form, picked.publicKeyText, activity)
        DimText("A Certificate belongs to the Key, so this applies to every server that uses it.")
    }
}

@Composable
private fun ImportKeyFields(form: HostEditorState, keyFormats: KeyFormats, activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    val pickKeyFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { readKeyText(activity.contentResolver, uri) }
                .onSuccess { form.importKey(it) }
                .onFailure { form.error = it.message }
        }
    }
    Button(onClick = { pickKeyFile.launch(arrayOf("*/*")) }) { Text("Pick Key File") }
    // PuTTY .ppk has always worked - sshj registers PuTTYKeyFile and the picker takes any MIME
    // type - but nothing said so, and users asked for a feature already there. Ed25519 .ppk is the
    // one exception, refused with its own message.
    DimText(KEY_FILE_FORMATS)
    OutlinedTextField(
        value = form.importedPem,
        onValueChange = { form.importKey(it) },
        label = { Text("Or paste Private Key") },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
        minLines = 3,
    )
    OutlinedTextField(
        value = form.importedPassphrase,
        onValueChange = { form.enterPassphrase(it) },
        label = { Text("Passphrase (if encrypted)") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        singleLine = true,
        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
    )
    form.importedKeyError?.let { ErrorText(it) }
    Button(
        onClick = { scope.launch { form.parseImportedKey(keyFormats) } },
        enabled = form.importedPem.isNotBlank(),
    ) { Text("Validate Key") }
    // The parsed line is machine truth; the "Parsed:" in front of it is prose.
    form.importedPublicKey?.let {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Parsed:", style = MaterialTheme.typography.bodySmall)
            MachineText(it, style = MaterialTheme.typography.bodySmall)
        }
    }
    CertificateFields(form, storedPublicKey = null, activity)
}

@Composable
private fun GenerateKeyFields(form: HostEditorState, credentialVault: CredentialVault, activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var busy by remember { mutableStateOf(false) }
    PickerRow(
        title = "Algorithm",
        modifier = Modifier.padding(horizontal = 16.dp),
        value = { DimText(form.generateAlgorithm.label) },
    ) { dismiss ->
        GeneratedKeyAlgorithm.entries.forEach { algorithm ->
            DropdownMenuItem(
                text = { Text(algorithm.label) },
                onClick = { form.generateAlgorithm = algorithm; dismiss() },
            )
        }
    }
    Button(
        enabled = !busy,
        onClick = {
            busy = true
            // RSA 3072 takes long enough on a phone to freeze the screen on Main.
            scope.launch {
                try {
                    form.generatedKey = withContext(Dispatchers.Default) {
                        generateKeyPair(form.generateAlgorithm, hostKeyLabel(form.label))
                    }
                } finally {
                    busy = false
                }
            }
        },
    ) { Text(if (form.generatedKey == null) "Generate Key" else "Generate Another") }
    form.generatedKey?.let { key ->
        Text(
            "Next, add this Public Key to ~/.ssh/authorized_keys on the server, then save:",
            style = MaterialTheme.typography.bodySmall,
        )
        MachineText(key.publicKeyLine, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = {
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Public Key", key.publicKeyLine))) }
            }) { Text("Copy Public Key") }
            // The Private Key is only in memory until then, and adding the public half to the
            // server means leaving Caret, when Android may end it.
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        form.generatedKeySaved(form.sealGeneratedKey(credentialVault, activity))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        form.error = e.message ?: "Could not save the Key"
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Save to Keys") }
        }
        DimText("Save it to Keys before you switch to another app: Android can close Caret, and the Key would be lost.")
    }
}

/** The optional Certificate offered with a Key. [storedPublicKey] is the saved Key's public line, if it is one. */
@Composable
private fun CertificateFields(form: HostEditorState, storedPublicKey: String?, activity: ComponentActivity) {
    val scope = rememberCoroutineScope()
    val pickCertificate = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val pickedFor = form.authKind to form.storedKeyId
        scope.launch {
            val text = runCatching { readKeyText(activity.contentResolver, uri) }
            if (form.authKind to form.storedKeyId != pickedFor) return@launch
            text.onSuccess { form.pickCertificate(it, storedPublicKey) }
                .onFailure { form.certificateUnreadable(it.message ?: "Could not read that File") }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { pickCertificate.launch(arrayOf("*/*")) }) { Text("Certificate (Optional)") }
        if (form.certificate != null) TextButton(onClick = { form.clearCertificate() }) { Text("Clear") }
    }
    form.certificateError?.let { ErrorText(it) }
    if (form.certificateDropped) {
        Text("Certificate cleared: it belonged to the previous Key.", style = MaterialTheme.typography.bodySmall)
    }
    if (form.certificate != null) {
        Text("Certificate loaded, offered instead of the bare Key.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ErrorText(text: String) {
    Text(text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

private fun AuthKind.label(): String =
    when (this) {
        AuthKind.PASSWORD -> "Password"
        AuthKind.STORED_KEY -> "Saved Key"
        AuthKind.IMPORT_KEY -> "Import a Key"
        AuthKind.GENERATE_KEY -> "Generate a Key"
        AuthKind.KEYBOARD_INTERACTIVE -> "Keyboard-interactive"
    }
