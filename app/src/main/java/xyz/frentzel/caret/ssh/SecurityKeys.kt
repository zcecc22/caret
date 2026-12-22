package xyz.frentzel.caret.ssh

import com.hierynomus.sshj.userauth.fido.SecurityKeySigner
import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import net.schmizz.sshj.userauth.password.PasswordUtils
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate

private val SECURITY_KEY_TYPES = setOf("sk-ssh-ed25519@openssh.com", "sk-ecdsa-sha2-nistp256@openssh.com")

/** A saved key that lives on a FIDO2 security key: [gate] reaches it, [label] names it in the prompts. */
data class SecurityKeyAccess(val gate: SecurityKeyGate, val label: String)

internal fun securityKeysOf(authMethod: AuthMethod, hops: List<ProxyHop>): List<SecurityKeyAccess> =
    (listOf(authMethod) + hops.map { it.authMethod }).mapNotNull { (it as? AuthMethod.PrivateKey)?.securityKey }

/** Whether an OpenSSH public key line (or a bare key type) is an `sk-*` security key. */
fun isSecurityKey(publicKeyLine: String?): Boolean =
    publicKeyLine?.trim()?.substringBefore(' ') in SECURITY_KEY_TYPES

/**
 * An `sk-*` key file with [signer] attached, so signing reaches the hardware. `SSHClient.loadKeys`
 * builds the same `OpenSSHKeyV1KeyFile` but gives no way to attach a signer.
 */
internal fun loadSecurityKey(privateKeyText: String, passphrase: String?, signer: SecurityKeySigner?): KeyProvider =
    OpenSSHKeyV1KeyFile().apply {
        setSecurityKeySigner(signer)
        init(privateKeyText, null, passphrase?.let { PasswordUtils.createOneOff(it.toCharArray()) })
    }
