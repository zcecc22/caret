package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.wire.SK_ECDSA_NISTP256
import xyz.frentzel.caret.ssh.wire.SK_SSH_ED25519

private val SECURITY_KEY_TYPES = setOf(SK_SSH_ED25519, SK_ECDSA_NISTP256)

/** A saved key that lives on a FIDO2 security key: [gate] reaches it, [label] names it in the prompts. */
data class SecurityKeyAccess(val gate: SecurityKeyGate, val label: String)

internal fun securityKeysOf(authMethod: AuthMethod, hops: List<ProxyHop>): List<SecurityKeyAccess> =
    (listOf(authMethod) + hops.map { it.authMethod }).mapNotNull { (it as? AuthMethod.PrivateKey)?.securityKey }

/** Whether an OpenSSH public key line (or a bare key type) is an `sk-*` security key. */
fun isSecurityKey(publicKeyLine: String?): Boolean =
    publicKeyLine?.trim()?.substringBefore(' ') in SECURITY_KEY_TYPES
