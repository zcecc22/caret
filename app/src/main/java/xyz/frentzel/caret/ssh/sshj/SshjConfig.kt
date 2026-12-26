package xyz.frentzel.caret.ssh.sshj

import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SecurityProfile
import net.schmizz.sshj.common.Factory
import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.transport.kex.KeyExchange
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.port.CryptoPolicy

// Once per process, before sshj's first use: Caret's provider order, and sshj told to look
// algorithms up in it instead of naming "BC" for everything. Order matters: setSecurityProvider(null)
// resets the register flag.
private val providersReady: Unit by lazy {
    CryptoProviders.install()
    SecurityUtils.setSecurityProvider(null)
    SecurityUtils.setRegisterBouncyCastle(false)
}

/**
 * Every algorithm sshj has, by SSH name: its LEGACY and DEFAULT profiles (DEFAULT adds ML-KEM when
 * a KEM is available, on Android through Bouncy Castle) plus Caret's sntrup761. [sshjConfig] takes
 * [CryptoPolicy]'s names from it in the policy's order; a name sshj can't serve is skipped.
 */
private class AlgorithmPool {
    private val legacy = DefaultConfig(SecurityProfile.LEGACY)
    private val default = DefaultConfig(SecurityProfile.DEFAULT)

    val keyExchange: Map<String, Factory.Named<KeyExchange>> =
        byName(default.keyExchangeFactories + legacy.keyExchangeFactories + Sntrup761X25519Sha512.factories())
    val ciphers = byName(default.cipherFactories + legacy.cipherFactories)
    val macs = byName(default.macFactories + legacy.macFactories)

    private fun <T> byName(factories: List<Factory.Named<T>>): Map<String, Factory.Named<T>> =
        factories.reversed().associateBy { it.name }
}

private val pool: AlgorithmPool by lazy {
    providersReady
    AlgorithmPool()
}

// RFC 8308: the client's ext-info marker rides in the key exchange list, last.
private const val EXT_INFO_CLIENT = "ext-info-c"

private fun <T> Map<String, Factory.Named<T>>.pick(names: List<String>): List<Factory.Named<T>> = names.mapNotNull(::get)

/**
 * sshj on Caret's provider order, offering exactly [policy]'s algorithms, signing through Caret's
 * signers, with a keepalive that expects a reply. sshj adds the strict key exchange marker
 * (`kex-strict-c-v00@openssh.com`, the Terrapin fix) itself.
 *
 * sshj's default keepalive (`KeepAliveProvider.HEARTBEAT`) sends `SSH_MSG_IGNORE`, which nothing
 * answers, so it never notices a dead path: a session whose network silently went away (a NAT
 * timeout, Wi-Fi to cellular) stayed "connected" until TCP gave up, many minutes later.
 * `KEEP_ALIVE` sends `keepalive@openssh.com` with want-reply and kills the transport after the
 * configured number of unanswered ones (LiveServerResilienceTest).
 */
internal fun sshjConfig(policy: CryptoPolicy): DefaultConfig {
    val algorithms = pool
    return DefaultConfig().apply {
        keyExchangeFactories = algorithms.keyExchange.pick(policy.keyExchange + EXT_INFO_CLIENT)
        cipherFactories = algorithms.ciphers.pick(policy.ciphers)
        macFactories = algorithms.macs.pick(policy.macs)
        signWithSshSigners()
        // Caret's own check (KnownHostsEntry.trusts). sshj's refuses the whole connection over a
        // certificate that is out of date or for another name, where the key in it would do.
        isVerifyHostKeyCertificates = false
        keepAliveProvider = KeepAliveProvider.KEEP_ALIVE
    }
}
