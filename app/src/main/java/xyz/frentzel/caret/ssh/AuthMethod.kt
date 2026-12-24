package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.Prompter

sealed class AuthMethod {
    data class Password(val password: String) : AuthMethod() {
        // Never the secret: a data class's own would put it in any log line or crash that prints this.
        override fun toString() = "Password(…)"
    }

    data class PrivateKey(
        val privateKeyPem: String,
        val passphrase: String?,
        /** The `-cert.pub` text alongside this key, if any - see `SshAuth.authenticate`. */
        val certificate: String? = null,
        val signApproval: SignApproval? = null,
        /** Set for an `sk-*` key: its signatures come from the security key, see [xyz.frentzel.caret.ssh.fido.FidoSigner]. */
        val securityKey: SecurityKeyAccess? = null,
    ) : AuthMethod() {
        override fun toString() = "PrivateKey(…)"
    }

    data class HardwareKey(
        val alias: String,
        val label: String,
        val signApproval: SignApproval? = null,
    ) : AuthMethod()

    data class KeyboardInteractive(val prompter: Prompter) : AuthMethod()
}
