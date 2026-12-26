package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.Prompter

/**
 * [hostId] is the saved server this came from, or null if there is none (tests).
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
    /** The saved server's Allow Legacy Algorithms; off unless it says otherwise. */
    val allowLegacyAlgorithms: Boolean = false,
) {
    val policy: CryptoPolicy get() = CryptoPolicy.of(allowLegacyAlgorithms)

    val label: String get() = sessionLabel(username, hostname, port)
}

/** What a Session is called: always with its port, which can be all that tells two apart. */
internal fun sessionLabel(username: String, hostname: String, port: Int) = "$username@$hostname:$port"

/** The keyboard-interactive prompters of these logins, Jump Hosts included, and who asks; [label] is the target. */
internal fun ConnectionSpec.prompters(label: String): List<Pair<Prompter, String>> = buildList {
    (authMethod as? AuthMethod.KeyboardInteractive)?.let { add(it.prompter to label) }
    for (hop in proxyHops) {
        (hop.authMethod as? AuthMethod.KeyboardInteractive)?.let { add(it.prompter to "${hop.username}@${hop.hostname}:${hop.port}") }
    }
}
