package xyz.frentzel.caret.feature.host

import androidx.activity.ComponentActivity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.HostEntity

/**
 * Saves the form: seals a new Credential if one was entered, then writes the server. A replaced
 * Password is deleted once nothing uses it; a Key from the Keys screen never is.
 */
internal suspend fun HostEditorState.save(
    existing: HostEntity?,
    hostDao: HostDao,
    credentialDao: CredentialDao,
    credentialVault: CredentialVault,
    activity: ComponentActivity,
) {
    val plan = planCredentialSave(
        authKind = authKind,
        storedKeyId = storedKeyId,
        keepExistingCredential = keepExistingCredential,
        certificateTouched = certificateTouched,
        existingCredentialId = existing?.credentialId,
    ).let { checkNotNull(it) { "Pick a Key first" } }
    plan.certificateTargetId?.let { credentialVault.setCertificate(it, certificate) }
    val credentialId = when (val choice = plan.credential) {
        is CredentialChoice.Existing -> choice.id
        is CredentialChoice.Stored -> choice.id
        CredentialChoice.SealNew -> sealNew(credentialVault, activity)
    }
    val base = existing ?: HostEntity(
        label = null, hostname = "", port = 22, username = "", credentialId = credentialId,
        createdAt = System.currentTimeMillis(),
    )
    val host = base.copy(
        label = label.trim().replace(Regex("\\s+"), " ").ifEmpty { null },
        // A space pasted or autocompleted at either end would make the server unreachable.
        hostname = hostname.trim(),
        port = checkNotNull(validPort(port)) { "Not a valid port: $port" },
        username = username.trim(),
        credentialId = credentialId,
        proxyJumpHostId = proxyJumpHostId,
        color = color,
        agentForwarding = agentForwarding,
        agentKeyIds = agentKeyIds,
        allowLegacyAlgorithms = allowLegacyAlgorithms,
    )
    try {
        // Not interrupted by a rotation: a write that happened but was reported as cancelled would
        // leave the form open, and saving again would add the server twice.
        withContext(NonCancellable) {
            if (existing == null) hostDao.insert(host) else hostDao.update(host)
            saved = true
        }
    } catch (e: Exception) {
        // The secret just sealed belongs to nothing, and no screen would list it.
        if (plan.credential == CredentialChoice.SealNew) {
            withContext(NonCancellable) { runCatching { credentialDao.getById(credentialId)?.let { credentialDao.delete(it) } } }
        }
        throw e
    }
    if (existing != null && existing.credentialId != credentialId) {
        // Nothing lists a replaced Password, so a rotation must not leave it behind.
        withContext(NonCancellable) { deleteCredentialIfOrphaned(existing.credentialId, existing.id, hostDao, credentialDao) }
    }
}

private suspend fun HostEditorState.sealNew(credentialVault: CredentialVault, activity: ComponentActivity): Long =
    when (authKind) {
        AuthKind.PASSWORD ->
            credentialVault.storePassword(password, label.ifBlank { null }, requireBiometric, activity)
        AuthKind.IMPORT_KEY -> credentialVault.storePrivateKey(
            importedPem,
            importedPassphrase.ifBlank { null },
            checkNotNull(importedPublicKey) { "The Key hasn't been read yet" },
            hostKeyLabel(label),
            requireBiometric,
            activity,
            certificate,
        )
        AuthKind.GENERATE_KEY -> sealGeneratedKey(credentialVault, activity)
        AuthKind.KEYBOARD_INTERACTIVE -> credentialVault.storeKeyboardInteractive(label.ifBlank { null })
        AuthKind.STORED_KEY -> error("a saved Key is not sealed again")
    }

/** Puts the generated Key in the Vault; it then shows in Keys. Returns its Credential's id. */
internal suspend fun HostEditorState.sealGeneratedKey(credentialVault: CredentialVault, activity: ComponentActivity): Long {
    val key = checkNotNull(generatedKey) { "No Key was generated" }
    return credentialVault.storePrivateKey(
        key.privateKeyPem, null, key.publicKeyLine, hostKeyLabel(label), requireBiometric, activity,
    )
}
