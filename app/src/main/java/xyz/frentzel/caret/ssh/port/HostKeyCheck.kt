package xyz.frentzel.caret.ssh.port

import xyz.frentzel.caret.ssh.wire.SshPublicKey

/**
 * Decides whether a server's host key is trusted. A backend asks during key exchange, on its own
 * thread, and may block there while the user decides.
 */
interface HostKeyCheck {
    /** True to continue with [key]; false aborts the connection. */
    fun verify(hostname: String, port: Int, key: SshPublicKey): Boolean

    /** Key types already trusted for this host, so key exchange can prefer them. */
    fun knownKeyTypes(hostname: String, port: Int): List<String>
}
