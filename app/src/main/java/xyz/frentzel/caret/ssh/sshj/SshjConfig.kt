package xyz.frentzel.caret.ssh.sshj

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

/** sshj's defaults, on Caret's provider order, signing through Caret's signers. */
internal fun sshjConfig(): DefaultConfig {
    providersReady
    return DefaultConfig().apply { signWithSshSigners() }
}
