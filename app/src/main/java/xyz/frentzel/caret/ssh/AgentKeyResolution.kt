package xyz.frentzel.caret.ssh

import androidx.activity.ComponentActivity
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.credentialLabel
import xyz.frentzel.caret.ssh.port.DecodedKey
import xyz.frentzel.caret.ssh.port.KeyFormats

/**
 * Parsed once so the PEM does not outlive this call. The certificate is dropped on purpose: the
 * agent matches blobs by exact bytes and refuses `*-cert-v01@openssh.com`, so a certificate-form
 * public key would be advertised and then never signable.
 */
internal fun KeyFormats.agentKeyFrom(auth: AuthMethod, label: String, credentialId: Long? = null): AgentKey =
    when (auth) {
        is AuthMethod.PrivateKey -> {
            val decoded = decode(auth.privateKeyPem, auth.passphrase)
            AgentKey(
                signerOf(decoded, auth, owner = null), label, auth.signApproval, auth.securityKey,
                (decoded as? DecodedKey.SecurityKey)?.key, credentialId,
            )
        }
        is AuthMethod.HardwareKey -> AgentKey(signerFor(auth), label, auth.signApproval, credentialId = credentialId)
        is AuthMethod.Password, is AuthMethod.KeyboardInteractive ->
            error("Only key credentials can be offered to an agent")
    }

/** Needs the Activity, since unsealing may prompt; this is why keys cannot be resolved inside [SshConnection]. */
internal suspend fun KeyFormats.resolveAgentKeys(
    keys: List<CredentialEntity>,
    credentialVault: CredentialVault,
    activity: ComponentActivity,
): List<AgentKey> =
    keys.map { agentKeyFrom(credentialVault.resolve(it.id, activity), credentialLabel(it), it.id) }
