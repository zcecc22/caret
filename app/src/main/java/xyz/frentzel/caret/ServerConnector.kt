package xyz.frentzel.caret

import androidx.activity.ComponentActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import xyz.frentzel.caret.core.crypto.isBiometricCancellation
import xyz.frentzel.caret.core.crypto.unlockFailureMessage
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.ui.offeredAgentKeys
import xyz.frentzel.caret.ssh.AgentKey
import xyz.frentzel.caret.ssh.resolveAgentKeys
import xyz.frentzel.caret.ssh.resolveConnectionSpec

/**
 * Connects to a saved server: resolves its Credential and Jump Hosts, unlocks the Keys to forward,
 * and opens the session. The only path from a saved server to a session, so none can lose its jump
 * hosts or its Keys on the way.
 */
internal class ServerConnector(
    private val container: AppContainer,
    private val activity: ComponentActivity,
    private val scope: CoroutineScope,
    private val onOpened: (sessionId: Long) -> Unit,
    private val onError: (title: String, message: String) -> Unit,
) {
    /** Servers whose Session is on its way: a second tap would open another. Main thread only. */
    private val connecting = mutableSetOf<Long>()

    fun connect(host: HostEntity) {
        if (!connecting.add(host.id)) return
        scope.launch {
            // A picked Key that no longer exists is not offered, so a deleted one is never forwarded.
            // No prompt: turning Agent Forwarding on and picking the Keys in the server's settings
            // is the consent. The session shows AGENT while they are offered, and each Signature
            // still asks where the Key wants it.
            var title = "Couldn't connect"
            try {
                val offered = offeredAgentKeys(host, host.agentKeyIds, container.credentialDao::getById)
                title = "Couldn't unlock Credential"
                val spec = resolveConnectionSpec(host, container.hostDao, container.credentialVault, activity)
                val agentKeys = unlock(offered)
                title = "Couldn't connect"
                val id = container.sessionManager.openSession(spec, agentKeys)
                onOpened(id)
                if (offered.isEmpty() && host.agentForwarding) {
                    // Forwarding is on but nothing can be offered: say so, or the switch reads as working.
                    val name = host.label?.takeIf { it.isNotBlank() } ?: host.hostname
                    container.sessionAlerts.notice(id, spec.hostname, "No Keys to forward for $name. Pick one in the server's settings.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A cancelled biometric prompt is the user changing their mind; only a genuine
                // failure (lockout, no credential) gets surfaced.
                if (!e.isBiometricCancellation()) onError(title, unlockFailureMessage(e))
            }
        }.invokeOnCompletion { connecting -= host.id }
    }

    /** A Key that can't be unlocked costs the forwarding, never the connection. */
    private suspend fun unlock(keys: List<CredentialEntity>): List<AgentKey> =
        try {
            container.sshBackend.keyFormats.resolveAgentKeys(keys, container.credentialVault, activity)
        } catch (e: CancellationException) {
            // The screen went away mid-prompt: abandon the connect instead of opening it without
            // the Keys the user approved.
            throw e
        } catch (e: Exception) {
            if (!e.isBiometricCancellation()) onError(
                "Agent Forwarding is off",
                "Couldn't unlock a Key to forward, so this connection has no Agent Forwarding: ${e.message ?: "unknown error"}",
            )
            emptyList()
        }
}
