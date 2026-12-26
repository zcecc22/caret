package xyz.frentzel.caret.feature.host

import android.os.Bundle
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.os.BundleCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import java.io.Serializable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.feature.keys.keyImportErrorMessage
import xyz.frentzel.caret.core.crypto.CredentialVault.CredentialSummary
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.GeneratedKey
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.certificateMatchesKey
import xyz.frentzel.caret.ssh.parsesAsCertificate
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.publicKeyComment
import xyz.frentzel.caret.ssh.publicKeyLineOf

internal enum class AuthKind { PASSWORD, STORED_KEY, IMPORT_KEY, GENERATE_KEY, KEYBOARD_INTERACTIVE }

/** What a server is saved with besides its Credential. */
internal data class HostFormFields(
    val label: String,
    val hostname: String,
    val port: String,
    val username: String,
    val color: Int?,
    val agentForwarding: Boolean,
    val agentKeyIds: List<Long>,
    val proxyJumpHostId: Long?,
    val allowLegacyAlgorithms: Boolean,
) : Serializable

internal fun HostEntity?.formFields() = HostFormFields(
    label = this?.label.orEmpty(),
    hostname = this?.hostname.orEmpty(),
    port = (this?.port ?: 22).toString(),
    username = this?.username.orEmpty(),
    color = this?.color,
    agentForwarding = this?.agentForwarding ?: false,
    agentKeyIds = this?.agentKeyIds.orEmpty(),
    proxyJumpHostId = this?.proxyJumpHostId,
    allowLegacyAlgorithms = this?.allowLegacyAlgorithms ?: false,
)

/** The part of [HostEditorState] that is written to disk if Android ends the process: never a secret. */
internal data class HostDraft(
    val hostId: Long?,
    val fields: HostFormFields,
    val authKind: AuthKind = AuthKind.PASSWORD,
    val originalAuthKind: AuthKind? = null,
    val describedCredentialId: Long? = null,
    val storedSecretPresent: Boolean = true,
    val storedKeyId: Long? = null,
    val requireBiometric: Boolean = false,
    val generateAlgorithm: GeneratedKeyAlgorithm = GeneratedKeyAlgorithm.ED25519,
    val certificate: String? = null,
    val certificateTouched: Boolean = false,
) : Serializable

/**
 * The server editor's form. Held by [HostEditors], not by the composable, so a rotation or a fold
 * loses nothing: a Key that was just generated may already be in the server's authorized_keys, and
 * losing its Private Key half would lock the user out of what they just set up.
 *
 * [Password][password], [Private Key][importedPem] and [Passphrase][importedPassphrase] live only
 * here, in memory. [draft] is what may be saved.
 */
@Stable
internal class HostEditorState(draft: HostDraft) {
    val hostId: Long? = draft.hostId

    var label by mutableStateOf(draft.fields.label)
    var hostname by mutableStateOf(draft.fields.hostname)
    var port by mutableStateOf(draft.fields.port)
    var username by mutableStateOf(draft.fields.username)
    var color by mutableStateOf(draft.fields.color)
    var agentForwarding by mutableStateOf(draft.fields.agentForwarding)
    var agentKeyIds by mutableStateOf(draft.fields.agentKeyIds)

    /** Null means "connect directly". */
    var proxyJumpHostId by mutableStateOf(draft.fields.proxyJumpHostId)
    var allowLegacyAlgorithms by mutableStateOf(draft.fields.allowLegacyAlgorithms)

    var authKind by mutableStateOf(draft.authKind)
        private set
    var originalAuthKind by mutableStateOf(draft.originalAuthKind)
        private set
    var storedKeyId by mutableStateOf(draft.storedKeyId)
        private set
    var requireBiometric by mutableStateOf(draft.requireBiometric)

    // A Credential can lack its sealed secret (a damaged or hand-edited database), and this is the
    // screen that fills one in. Assumed present until described, so the notice never flashes.
    var storedSecretPresent by mutableStateOf(draft.storedSecretPresent)
        private set
    private var describedCredentialId = draft.describedCredentialId

    var password by mutableStateOf("")

    var importedPem by mutableStateOf("")
        private set
    var importedPassphrase by mutableStateOf("")
        private set
    private var parsedPublicKey by mutableStateOf<String?>(null)
    var importedKeyError by mutableStateOf<String?>(null)
        private set

    /** The label only sets the comment, so it is applied here rather than by parsing the Key again. */
    val importedPublicKey: String? get() = parsedPublicKey?.let { withPublicKeyComment(it, hostKeyLabel(label)) }

    var generatedKey by mutableStateOf<GeneratedKey?>(null)
    var generateAlgorithm by mutableStateOf(draft.generateAlgorithm)

    // Shared by the import and saved-Key forms. Touched: the user picked or cleared one here, so
    // saving writes it back.
    var certificate by mutableStateOf(draft.certificate)
        private set
    var certificateTouched by mutableStateOf(draft.certificateTouched)
        private set
    var certificateError by mutableStateOf<String?>(null)
        private set
    var certificateDropped by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)

    /** In the database, so the form is done with. Seen by whichever screen shows it, also one a rotation just made. */
    var saved by mutableStateOf(false)

    /** A save in flight: a second tap on Save would otherwise insert the new server twice. */
    var saving by mutableStateOf(false)

    /** More than a character at once was pasted: an address or `ssh` command then fills in all it names. */
    fun enterHostname(text: String) {
        // What changed, not how much longer it got: a paste can replace something longer.
        val before = text.commonPrefixWith(hostname).length
        val after = text.drop(before).commonSuffixWith(hostname.drop(before)).length
        val pasted = if (text.length - before - after > 1) parsePastedAddress(text) else null
        hostname = pasted?.hostname ?: text
        pasted?.port?.let { port = it }
        pasted?.username?.let { username = it }
    }

    fun fields() = HostFormFields(
        label, hostname, port, username, color, agentForwarding, agentKeyIds, proxyJumpHostId, allowLegacyAlgorithms,
    )

    fun draft() = HostDraft(
        hostId, fields(), authKind, originalAuthKind, describedCredentialId, storedSecretPresent, storedKeyId,
        requireBiometric, generateAlgorithm, certificate, certificateTouched,
    )

    /**
     * Seeds the sign-in choice from the server's saved Credential, once per Credential: a screen
     * that comes back keeps what the user picked. A Private Key with a sealed secret shows as a
     * saved Key, since every such Key is on the Keys screen; one without shows as Import a Key, so
     * its Key can be entered.
     */
    fun describe(credentialId: Long, summary: CredentialSummary) {
        if (credentialId == describedCredentialId) return
        val kind = when (summary.type) {
            CredentialType.PASSWORD -> AuthKind.PASSWORD
            CredentialType.PRIVATE_KEY -> if (summary.hasStoredSecret) AuthKind.STORED_KEY else AuthKind.IMPORT_KEY
            CredentialType.KEYBOARD_INTERACTIVE -> AuthKind.KEYBOARD_INTERACTIVE
            CredentialType.HARDWARE_KEY -> AuthKind.STORED_KEY
        }
        if (kind == AuthKind.STORED_KEY) storedKeyId = credentialId
        authKind = kind
        originalAuthKind = kind
        storedSecretPresent = summary.hasStoredSecret
        requireBiometric = summary.requireBiometric
        certificate = summary.certificate
        describedCredentialId = credentialId
    }

    /**
     * Save may leave the Credential alone: an edited server, still on its own kind of sign-in,
     * nothing typed that would replace it, and something actually stored to keep. Without this,
     * renaming a server would need its Password again.
     */
    val keepExistingCredential: Boolean
        get() = hostId != null && authKind == originalAuthKind && storedSecretPresent &&
            when (authKind) {
                AuthKind.PASSWORD -> password.isEmpty()
                AuthKind.STORED_KEY -> false
                AuthKind.IMPORT_KEY -> importedPem.isBlank()
                AuthKind.GENERATE_KEY -> generatedKey == null
                AuthKind.KEYBOARD_INTERACTIVE -> true
            }

    fun canSave(loginKeyIds: List<Long>): Boolean =
        !saving && hostname.isNotBlank() && isHostname(hostname) && username.isNotBlank() && validPort(port) != null &&
            (keepExistingCredential ||
                when (authKind) {
                    AuthKind.PASSWORD -> password.isNotEmpty()
                    AuthKind.STORED_KEY -> storedKeyId in loginKeyIds
                    AuthKind.IMPORT_KEY -> parsedPublicKey != null
                    AuthKind.GENERATE_KEY -> generatedKey != null
                    AuthKind.KEYBOARD_INTERACTIVE -> true
                })

    fun hasUnsavedChanges(existing: HostEntity?): Boolean {
        val saved = existing.formFields()
        val now = fields()
        return now.copy(agentKeyIds = emptyList()) != saved.copy(agentKeyIds = emptyList()) ||
            now.agentKeyIds.toSet() != saved.agentKeyIds.toSet() ||
            password.isNotEmpty() || importedPem.isNotBlank() || generatedKey != null || certificateTouched ||
            authKind != (originalAuthKind ?: AuthKind.PASSWORD) ||
            (authKind == AuthKind.STORED_KEY && storedKeyId != existing?.credentialId)
    }

    /** [storedCertificate] is the picked saved Key's own, when switching to one. */
    fun pickAuthKind(kind: AuthKind, storedCertificate: String?) {
        val leavingStoredKey = authKind == AuthKind.STORED_KEY
        authKind = kind
        if (kind == AuthKind.STORED_KEY) resetCertificate(storedCertificate)
        else if (leavingStoredKey) resetCertificate(null)
    }

    fun pickStoredKey(id: Long, storedCertificate: String?) {
        if (storedKeyId != id) resetCertificate(storedCertificate)
        storedKeyId = id
    }

    /** The Key [generatedKey] is now in the Vault as [id], and is what this server will sign in with. */
    fun generatedKeySaved(id: Long) {
        generatedKey = null
        error = null
        pickAuthKind(AuthKind.STORED_KEY, storedCertificate = null)
        storedKeyId = id
    }

    // A form switch or a different saved Key must not inherit what was picked for the other.
    private fun resetCertificate(certificate: String?) {
        // Sticky: picking a saved Key resets again with nothing touched, which must not hide the notice.
        if (certificateTouched && this.certificate != null) certificateDropped = true
        this.certificate = certificate
        certificateTouched = false
        certificateError = null
    }

    fun enterPassphrase(passphrase: String) {
        importedPassphrase = passphrase
        parsedPublicKey = null
    }

    fun importKey(pem: String) {
        importedPem = pem
        error = null
        parsedPublicKey = null
        certificateDropped = false
        if (!certificateTouched) certificate = null
    }

    /** Parses the entered Key off the main thread: an encrypted Key's KDF can take seconds. */
    suspend fun parseImportedKey(keyFormats: KeyFormats) {
        val pem = importedPem
        val passphrase = importedPassphrase
        parsedPublicKey = null
        importedKeyError = null
        if (pem.isBlank()) return
        val result = withContext(Dispatchers.Default) {
            runCatching { keyFormats.publicKeyLineOf(pem, passphrase.ifBlank { null }) }
        }
        if (pem != importedPem || passphrase != importedPassphrase) return
        parsedPublicKey = result.getOrNull()
        importedKeyError = result.exceptionOrNull()?.let(::keyImportErrorMessage)
        // Picked for the Key that was here before this one.
        val picked = certificate
        val line = parsedPublicKey
        if (picked != null && line != null && !certificateMatchesKey(picked, line)) resetCertificate(null)
    }

    /**
     * Takes the text of a picked Certificate file, if it is for the Key it would be used with.
     * [storedPublicKey] is the saved Key's public line. No Private Key is needed: a Certificate
     * names the Key it certifies.
     */
    fun pickCertificate(text: String, storedPublicKey: String?) {
        certificateDropped = false
        val publicKey = if (authKind == AuthKind.STORED_KEY) storedPublicKey else parsedPublicKey
        certificateError = certificateProblem(text, publicKey)
        if (certificateError == null) {
            certificate = text.trim()
            certificateTouched = true
        }
    }

    fun certificateUnreadable(message: String) {
        certificateError = message
    }

    fun clearCertificate() {
        certificate = null
        certificateTouched = true
        certificateError = null
        certificateDropped = false
    }
}

/** Why the Certificate in [text] can't go with the Key in [publicKeyLine], or null if it can. */
internal fun certificateProblem(text: String, publicKeyLine: String?): String? = when {
    !parsesAsCertificate(text) -> "Not an OpenSSH Certificate"
    publicKeyLine == null -> "Load the Private Key first."
    !certificateMatchesKey(text, publicKeyLine) -> "That Certificate is for a different Key."
    else -> null
}

/** The one server editor open at a time, kept across recreation of the activity. */
internal class HostEditors(handle: SavedStateHandle) : ViewModel() {
    private var restored: HostDraft? =
        handle.get<Bundle>(DRAFT)?.let { BundleCompat.getSerializable(it, DRAFT, HostDraft::class.java) }
    private var current: HostEditorState? = null

    init {
        handle.setSavedStateProvider(DRAFT) {
            Bundle().apply { current?.let { putSerializable(DRAFT, it.draft()) } }
        }
    }

    /** The open editor for [existing] (null for a new server), or a fresh one. */
    fun open(existing: HostEntity?): HostEditorState {
        current?.takeIf { it.hostId == existing?.id }?.let { return it }
        val draft = restored?.takeIf { it.hostId == existing?.id } ?: HostDraft(existing?.id, existing.formFields())
        restored = null
        return HostEditorState(draft).also { current = it }
    }

    /** Forgets the form, secrets included. */
    fun close() {
        current = null
        restored = null
    }

    private companion object {
        const val DRAFT = "host_draft"
    }
}

/** Swaps the comment, which may itself contain spaces, after an OpenSSH line's type and key. */
internal fun withPublicKeyComment(line: String, label: String?): String =
    line.split(' ', limit = 3).take(2).joinToString(" ") + " " + publicKeyComment(label)

internal fun hostKeyLabel(hostLabel: String?): String? =
    hostLabel?.takeIf { it.isNotBlank() }?.let { "$it key" }

/** The TCP port range; 0 and anything above 65535 would only fail later, at connect. */
internal fun validPort(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..65535 }
