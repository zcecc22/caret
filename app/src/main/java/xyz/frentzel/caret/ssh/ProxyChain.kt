package xyz.frentzel.caret.ssh

import androidx.activity.ComponentActivity
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.port.SshClient
import xyz.frentzel.caret.ssh.port.SshTunnel

/** In dial order, farthest from the target first. A bastion authenticates like any other host. */
data class ProxyHop(
    val hostname: String,
    val port: Int,
    val username: String,
    val authMethod: AuthMethod,
    /** This jump server's own Allow Legacy Algorithms setting: each hop is its own key exchange. */
    val policy: CryptoPolicy = CryptoPolicy.MODERN,
)

/** Not the final hop, which the caller owns. Empty when no jump is configured. */
class ProxyChainResources internal constructor(
    private val clients: List<SshClient>,
    private val channels: List<SshTunnel>
) {
    /**
     * Deepest hop first, the reverse of build order: a link further out is still carrying traffic for
     * everything dialled through it. Call only once the caller's own final-hop client is down.
     * `runCatching` per resource, since one dead link is the common case and must not strand the rest.
     */
    fun disconnect() {
        for (i in channels.indices.reversed()) runCatching { channels[i].close() }
        for (i in clients.indices.reversed()) runCatching { clients[i].close() }
    }
}

/**
 * [SshClient.connectVia] over a hand-rolled relay: each hop opens a `direct-tcpip` channel
 * ([SshClient.openTunnel]) through the previous hop's authenticated client, and [finalSsh] connects
 * the same way, so a chained connection is indistinguishable from a direct one afterwards.
 *
 * One [hostKeyVerifier] covers every hop including the target, so a bastion gets no relaxed policy.
 * A refused host key fails the hop it was presented on, whether it was unknown or changed.
 *
 * A failure partway through tears down everything already opened, so a caller that never sees a
 * successful return owns nothing but [finalSsh].
 *
 * [checkOpen] runs before every dial and throws to abandon the chain, and [onHopClient] sees each
 * hop's client before it dials: together they let a caller that is closed mid-connect stop the
 * chain and close the hop still logging in, which it could not otherwise reach.
 */
internal fun connectChainAndAuthenticate(
    backend: SshBackend,
    finalSsh: SshClient,
    hops: List<ProxyHop>,
    targetHost: String,
    targetPort: Int,
    targetUsername: String,
    targetAuthMethod: AuthMethod,
    hostKeyVerifier: HostKeyCheck,
    signOwner: Any = Any(),
    signatureLog: SignatureLog = SignatureLog.None,
    checkOpen: () -> Unit = {},
    onHopClient: (SshClient) -> Unit = {},
    tracer: ConnectTracer? = null,
): ProxyChainResources {
    val targetSign = SignTarget(signOwner, "$targetUsername@$targetHost:$targetPort", signatureLog)
    tracer?.plan(
        hops.mapIndexed { i, hop -> ConnectTracer.Machine(hop.hostname, hop.hostname, hop.port, isTarget = false, direct = i == 0) } +
            ConnectTracer.Machine(targetHost, targetHost, targetPort, isTarget = true, direct = hops.isEmpty()),
    )
    if (hops.isEmpty()) {
        checkOpen()
        tracer?.next()
        connectAndAuthenticate(
            finalSsh,
            targetHost,
            targetPort,
            targetUsername,
            targetAuthMethod,
            hostKeyVerifier,
            targetSign,
            backend.keyFormats,
            tracer,
        )
        return ProxyChainResources(emptyList(), emptyList())
    }
    val clients = mutableListOf<SshClient>()
    val channels = mutableListOf<SshTunnel>()
    // Agent forwarding is attached to finalSsh alone, by the caller. Each hop is its own client
    // with its own key exchange, so a jump host sees neither a forwarded channel nor a signature.
    try {
        var previous: SshClient? = null
        for (hop in hops) {
            val client = backend.newClient(policy = hop.policy)
            // Registered before it connects: a hop that gets as far as TCP or KEX and then fails
            // (refused host key, rejected auth) must be torn down with the rest, not left open.
            clients += client
            onHopClient(client)
            checkOpen()
            val prev = previous
            val hopSign = SignTarget(signOwner, "Jump Host ${hop.username}@${hop.hostname}:${hop.port}", signatureLog)
            tracer?.next()
            if (prev == null) {
                connectAndAuthenticate(
                    client,
                    hop.hostname,
                    hop.port,
                    hop.username,
                    hop.authMethod,
                    hostKeyVerifier,
                    hopSign,
                    backend.keyFormats,
                    tracer,
                )
            } else {
                val channel = prev.openTunnel(hop.hostname, hop.port)
                channels += channel
                tracer?.done(ConnectStep.REACH)
                connectViaAndAuthenticate(
                    client,
                    channel,
                    hop.username,
                    hop.authMethod,
                    hostKeyVerifier,
                    hopSign,
                    backend.keyFormats,
                    tracer,
                )
            }
            previous = client
        }
        checkOpen()
        tracer?.next()
        val finalChannel = previous!!.openTunnel(targetHost, targetPort)
        channels += finalChannel
        tracer?.done(ConnectStep.REACH)
        connectViaAndAuthenticate(
            finalSsh,
            finalChannel,
            targetUsername,
            targetAuthMethod,
            hostKeyVerifier,
            targetSign,
            backend.keyFormats,
            tracer,
        )
        return ProxyChainResources(clients, channels)
    } catch (e: Exception) {
        for (i in channels.indices.reversed()) runCatching { channels[i].close() }
        for (i in clients.indices.reversed()) runCatching { clients[i].close() }
        throw e
    }
}

/**
 * Every jump host that has to be dialled before [target], farthest first. Empty means connect
 * directly.
 *
 * A cycle and a dangling jump id both raise [IllegalStateException] with a message written for the
 * user, instead of looping forever or dereferencing a null. The dangling case cannot arise through
 * this app's own delete path - `HostEntity.proxyJumpHostId` is `onDelete = RESTRICT` - but a
 * restored backup or direct database surgery can still produce one.
 */
suspend fun resolveProxyChain(target: HostEntity, hostDao: HostDao): List<HostEntity> {
    val chain = mutableListOf<HostEntity>()
    val visited = mutableSetOf(target.id)
    var current = target
    while (true) {
        val jumpId = current.proxyJumpHostId ?: break
        check(visited.add(jumpId)) {
            "Proxy jump chain for ${target.label ?: target.hostname} has a cycle: it loops back to a server already earlier in the chain."
        }
        val jumpHost =
            hostDao.getById(jumpId)
                ?: error("The Jump Host configured for ${target.label ?: target.hostname} no longer exists.")
        chain += jumpHost
        current = jumpHost
    }
    return chain.asReversed()
}

/**
 * [resolveProxyChain] with each hop's own credential resolved through the same [CredentialVault]
 * every host uses. [activity] is forwarded unchanged, so a biometric-gated hop prompts exactly like
 * a biometric-gated target.
 */
suspend fun resolveProxyHops(
    target: HostEntity,
    hostDao: HostDao,
    credentialVault: CredentialVault,
    activity: ComponentActivity?,
): List<ProxyHop> =
    resolveProxyChain(target, hostDao).map { host ->
        ProxyHop(
            host.hostname,
            host.port,
            host.username,
            credentialVault.resolve(host.credentialId, activity),
            CryptoPolicy.of(host.allowLegacyAlgorithms),
        )
    }

suspend fun resolveConnectionSpec(
    host: HostEntity,
    hostDao: HostDao,
    credentialVault: CredentialVault,
    activity: ComponentActivity?,
): ConnectionSpec {
    val authMethod = credentialVault.resolve(host.credentialId, activity)
    val hops = resolveProxyHops(host, hostDao, credentialVault, activity)
    return ConnectionSpec(
        host.hostname,
        host.port,
        host.username,
        authMethod,
        hostId = host.id,
        proxyHops = hops,
        allowLegacyAlgorithms = host.allowLegacyAlgorithms,
    )
}
