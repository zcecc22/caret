package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.fido.FidoSigner
import xyz.frentzel.caret.ssh.port.DecodedKey
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.port.SshClient
import xyz.frentzel.caret.ssh.port.SshTunnel
import xyz.frentzel.caret.ssh.sign.CertificateSigner
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey

/**
 * Connect and authenticate one [SshClient]: the half of "open an SSH connection" that has nothing
 * to do with the PTY and shell that follow. A Jump Host and the target both go through it.
 *
 * Blocking; callers run it on [kotlinx.coroutines.Dispatchers.IO]. [hostKeyVerifier] is mandatory,
 * as in `SshConnection.connect`: there is no accept-all fallback anywhere in this codebase.
 */
internal fun connectAndAuthenticate(
    ssh: SshClient,
    host: String,
    port: Int,
    username: String,
    authMethod: AuthMethod,
    hostKeyVerifier: HostKeyCheck,
    signTarget: SignTarget,
    keyFormats: KeyFormats,
    tracer: ConnectTracer? = null,
) {
    ssh.connect(host, port, tracer?.watching(hostKeyVerifier) ?: hostKeyVerifier)
    authenticate(ssh, username, authMethod, signTarget, keyFormats)
    tracer?.done(ConnectStep.SIGN_IN)
}

/**
 * [connectAndAuthenticate]'s twin for a hop reached through an open ProxyJump [tunnel]. The host
 * key policy is the same as a direct connection's, never relaxed for a hop.
 */
internal fun connectViaAndAuthenticate(
    ssh: SshClient,
    tunnel: SshTunnel,
    username: String,
    authMethod: AuthMethod,
    hostKeyVerifier: HostKeyCheck,
    signTarget: SignTarget,
    keyFormats: KeyFormats,
    tracer: ConnectTracer? = null,
) {
    ssh.connectVia(tunnel, tracer?.watching(hostKeyVerifier) ?: hostKeyVerifier)
    authenticate(ssh, username, authMethod, signTarget, keyFormats)
    tracer?.done(ConnectStep.SIGN_IN)
}

/** Shared by [connectAndAuthenticate] and [connectViaAndAuthenticate] so the two cannot drift. */
private fun authenticate(
    ssh: SshClient,
    username: String,
    authMethod: AuthMethod,
    signTarget: SignTarget,
    keyFormats: KeyFormats,
) {
    when (authMethod) {
        is AuthMethod.Password -> ssh.authPassword(username, authMethod.password)
        // Gated here and not in signerFor: the agent's keys are gated per request instead.
        is AuthMethod.PrivateKey ->
            ssh.authPublicKey(username, keyFormats.signerFor(authMethod, signTarget).forLogin(authMethod.signApproval, signTarget))
        is AuthMethod.HardwareKey ->
            ssh.authPublicKey(username, signerFor(authMethod).forLogin(authMethod.signApproval, signTarget))
        is AuthMethod.KeyboardInteractive -> ssh.authKeyboardInteractive(username, authMethod.prompter)
    }
}

/** Asked about if the Key wants that, and recorded either way. */
private fun SshSigner.forLogin(approval: SignApproval?, target: SignTarget): SshSigner =
    gatedBy(approval, target).recordedIn(target.log, "Authentication to ${target.name}", requestedBy = null)

/**
 * The seam [authenticate]'s `PrivateKey` branch uses: the key file decoded, a security key given its
 * signer (owned by [signTarget], so closing the session cancels a waiting prompt), and a certificate,
 * if there is one, offered in place of the bare key.
 */
internal fun KeyFormats.signerFor(authMethod: AuthMethod.PrivateKey, signTarget: SignTarget? = null): SshSigner {
    val base = signerOf(decode(authMethod.privateKeyPem, authMethod.passphrase), authMethod, signTarget?.owner)
    val certificate = authMethod.certificate ?: return base
    val certificateKey = SshPublicKey.fromLine(certificate)?.takeIf { it.isCertificate }
        ?: throw IllegalArgumentException("The Certificate stored with this Key isn't an OpenSSH Certificate.")
    return CertificateSigner(base, certificateKey)
}

/** The bare key's signer, for login and for the agent. */
internal fun signerOf(decoded: DecodedKey, authMethod: AuthMethod.PrivateKey, owner: Any?): SshSigner =
    when (decoded) {
        is DecodedKey.Software -> JcaSigner(decoded.privateKey, decoded.publicKey)
        is DecodedKey.SecurityKey -> {
            val access = authMethod.securityKey
                ?: throw IllegalStateException("This Key is on a Security Key, but no Security Key prompt is set up for it.")
            FidoSigner(access.gate, access.label, owner ?: access, decoded.key)
        }
    }
