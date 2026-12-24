package xyz.frentzel.caret.feature.host

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.KeyEnrolment
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ui.design.AlertDialog
import xyz.frentzel.caret.ui.design.CollapsibleSection
import xyz.frentzel.caret.ui.design.LocalReadableInset
import xyz.frentzel.caret.ui.design.ScreenScaffold
import xyz.frentzel.caret.ui.design.destructiveButtonColors

/**
 * Add or edit a server; [existing] is null for a new one, and must already be loaded when it isn't.
 * The form lives in [HostEditors], so a rotation loses nothing.
 *
 * Saving with a new Password or Key seals a fresh Credential and points the server at it.
 * [AuthKind.STORED_KEY] points it at a Key from the Keys screen and seals nothing.
 */
@Composable
fun AddEditHostScreen(
    existing: HostEntity?,
    hostDao: HostDao,
    credentialVault: CredentialVault,
    keyFormats: KeyFormats,
    credentialDao: CredentialDao,
    keyEnrolment: KeyEnrolment,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalActivity.current as ComponentActivity
    val scope = rememberCoroutineScope()
    val editors = remember(activity) { ViewModelProvider(activity)[HostEditors::class.java] }
    // Remembered, so the screen sliding out after a save doesn't open a fresh form.
    val form = remember(existing?.id) { editors.open(existing) }

    val storedKeysFlow = remember(credentialDao) { credentialDao.observeAll() }
    val storedKeys by storedKeysFlow.collectAsState<List<CredentialEntity>, List<CredentialEntity>?>(initial = null)
    val loginKeys = storedKeys.orEmpty().filter {
        (it.type == CredentialType.PRIVATE_KEY.name && it.secretCiphertext != null) ||
            (it.type == CredentialType.HARDWARE_KEY.name && it.keystoreAlias != null)
    }

    LaunchedEffect(existing?.credentialId) {
        val credentialId = existing?.credentialId ?: return@LaunchedEffect
        credentialVault.describe(credentialId)?.let { form.describe(credentialId, it) }
    }

    // Save needs the parsed public line, so parse as the Key is entered rather than behind a
    // button nobody knew was required. Debounced: an encrypted Key's KDF is slow.
    LaunchedEffect(form.importedPem, form.importedPassphrase) {
        delay(300)
        form.parseImportedKey(keyFormats)
    }

    fun done() {
        editors.close()
        onDone()
    }

    fun save() {
        if (form.saving) return
        form.saving = true
        scope.launch {
            try {
                form.save(existing, hostDao, credentialDao, credentialVault, activity)
                done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                form.error = e.message ?: "Failed to save server"
            } finally {
                form.saving = false
            }
        }
    }

    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    fun leave() {
        if (form.hasUnsavedChanges(existing)) confirmDiscard = true else done()
    }
    BackHandler { leave() }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard changes?") },
            text = { Text("Your changes to this server haven't been saved.") },
            confirmButton = {
                TextButton(colors = destructiveButtonColors(), onClick = { confirmDiscard = false; done() }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep Editing") } },
        )
    }

    ScreenScaffold(
        title = if (existing == null) "Add server" else "Edit server",
        onBack = ::leave,
        modifier = modifier,
        // Save in the bar, always in reach on a long form; back is Cancel, with the unsaved-changes check.
        actions = {
            TextButton(onClick = ::save, enabled = form.canSave(loginKeys.map { it.id })) { Text("Save") }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LocalReadableInset.current)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // At the top, not by a bottom Save button: Save is in the bar, so this is where it's seen.
            form.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            ServerFields(form)
            SignInFields(form, storedKeys, loginKeys, keyFormats, credentialVault, activity)
            ConnectionFields(form, hostDao, storedKeys)
            AppearanceFields(form)
            if (existing != null) {
                CollapsibleSection("Key Enrolment") {
                    KeyEnrolmentSection(
                        host = existing,
                        credentialVault = credentialVault,
                        hostDao = hostDao,
                        keyEnrolment = keyEnrolment,
                        credentialDao = credentialDao,
                        activity = activity,
                    )
                }
            } else {
                DimText("Key Enrolment appears here once the server is saved.")
            }
        }
    }
}
