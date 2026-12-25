package xyz.frentzel.caret.feature.keys

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import xyz.frentzel.caret.core.crypto.hasBiometric
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.readKeyText
import xyz.frentzel.caret.ui.design.AlertDialog

/**
 * Shared shell for generate and import. [onConfirm] returns the failure, or `null` on success,
 * and the dialog closes only on success. `requireBiometric` is, for a Key in Secure Hardware, a
 * fingerprint for every Signature, enforced by the security chip.
 */
@Composable
internal fun AddKeyDialog(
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
    var enforceFingerprint by rememberSaveable { mutableStateOf(false) }
    val hasBiometric = remember(context) { context.hasBiometric() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val ecdsaPicked = algorithms.isNotEmpty() && algorithm == GeneratedKeyAlgorithm.ECDSA_P256
    val hardwareOn = ecdsaPicked && secureHardware

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        secure = importing,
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
                    Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Pick Key File") }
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
                if (hardwareOn) {
                    SettingsSwitch(
                        title = "Require Fingerprint for Every Signature",
                        description = when {
                            !hasBiometric -> "Set up a fingerprint first."
                            enforceFingerprint ->
                                "The security chip refuses to sign without it. Adding a fingerprint to this phone ends this Key for good."
                            else -> null
                        },
                        checked = enforceFingerprint,
                        onCheckedChange = { enforceFingerprint = it },
                        enabled = hasBiometric,
                    )
                } else {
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
                            if (hardwareOn) enforceFingerprint else requireBiometric,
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
