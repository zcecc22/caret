package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.CryptoPolicy

/**
 * [hostId] is null for an unsaved quick-connect, and [proxyHops] is then empty, there being no
 * saved host row to carry it.
 *
 * [proxyHops] arrives already resolved, chain walked and each hop's credential decrypted, by
 * whichever screen built the spec. That resolution needs an `Activity` for a biometric-gated hop
 * credential, so it cannot happen down in SessionManager or [SshConnection].
 */
data class ConnectionSpec(
    val hostname: String,
    val port: Int,
    val username: String,
    val authMethod: AuthMethod,
    val hostId: Long?,
    val proxyHops: List<ProxyHop> = emptyList(),
    /** The saved server's Allow Legacy Algorithms; off for a quick-connect. */
    val allowLegacyAlgorithms: Boolean = false,
) {
    val policy: CryptoPolicy get() = CryptoPolicy.of(allowLegacyAlgorithms)
}
