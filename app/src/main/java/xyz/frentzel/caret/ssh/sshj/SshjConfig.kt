package xyz.frentzel.caret.ssh.sshj

import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.common.SecurityUtils
import xyz.frentzel.caret.core.crypto.CryptoProviders

// Once per process, before sshj's first use: Caret's provider order, and sshj told to look
// algorithms up in it instead of naming "BC" for everything. Order matters: setSecurityProvider(null)
// resets the register flag.
private val providersReady: Unit by lazy {
    CryptoProviders.install()
    SecurityUtils.setSecurityProvider(null)
    SecurityUtils.setRegisterBouncyCastle(false)
}

/**
 * sshj's defaults, on Caret's provider order, signing through Caret's signers, with a keepalive
 * that expects a reply.
 *
 * sshj's default keepalive (`KeepAliveProvider.HEARTBEAT`) sends `SSH_MSG_IGNORE`, which nothing
 * answers, so it never notices a dead path: a session whose network silently went away (a NAT
 * timeout, Wi-Fi to cellular) stayed "connected" until TCP gave up, many minutes later.
 * `KEEP_ALIVE` sends `keepalive@openssh.com` with want-reply and kills the transport after the
 * configured number of unanswered ones (LiveServerResilienceTest).
 */
internal fun sshjConfig(): DefaultConfig {
    providersReady
    return DefaultConfig().apply {
        signWithSshSigners()
        keepAliveProvider = KeepAliveProvider.KEEP_ALIVE
    }
}
