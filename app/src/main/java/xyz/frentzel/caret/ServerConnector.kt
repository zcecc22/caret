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
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.ssh.SignApproval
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
                    container.sessionAlerts.notice(id, spec.hostname, "No Keys to forward for $name. Pick one in the Server's settings.")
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

    /** Sessions being retried, until their Credential is unlocked. Main thread only. */
    private val retrying = mutableSetOf<Long>()

    /**
     * Retries a Session that ended, or waits to reconnect, with its server as it is saved now, so a corrected Password or setting
     * counts. Of the Keys it forwarded, one the server no longer forwards, or that was deleted, is left
     * out, and one set to confirm Signatures since asks; none is added. If the Credential can't be unlocked, the Session stays as it was.
     */
    fun reconnect(sessionId: Long) {
        val summary = container.sessionManager.summaries.value.firstOrNull { it.id == sessionId } ?: return
        if (summary.status != SessionStatus.FAILED && summary.status != SessionStatus.DISCONNECTED && !summary.waitingToRetry) return
        val hostId = summary.hostId ?: return container.sessionManager.reconnectNow(sessionId)
        if (!retrying.add(sessionId)) return
        scope.launch {
            try {
                // Deleted since: the Session can still be retried as it was, without the Keys.
                val host = container.hostDao.getById(hostId)
                val spec = host?.let { resolveConnectionSpec(it, container.hostDao, container.credentialVault, activity) }
                val forwarded = offeredAgentKeys(host, host?.agentKeyIds.orEmpty(), container.credentialDao::getById).associateBy { it.id }
                container.sessionManager.reconnectNow(sessionId, spec) { key ->
                    forwarded[key.credentialId]?.let { saved ->
                        if (saved.confirmEachSignature && key.signApproval == null) {
                            key.asking(SignApproval(container.signatureGate, key.label))
                        } else key
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!e.isBiometricCancellation()) onError("Couldn't unlock Credential", unlockFailureMessage(e))
            }
        }.invokeOnCompletion { retrying -= sessionId }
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
