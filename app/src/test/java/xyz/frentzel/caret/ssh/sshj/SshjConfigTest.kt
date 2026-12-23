package xyz.frentzel.caret.ssh.sshj

import net.schmizz.sshj.common.SecurityUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.port.CryptoPolicy

class SshjConfigTest {
    @Test
    fun `sshj looks providers up in JCA order, once its config is built`() {
        sshjConfig(CryptoPolicy.MODERN)
        assertNull(SecurityUtils.getSecurityProvider())
        assertEquals(CryptoProviders.PINNED_NAME, SecurityUtils.getSignature("Ed25519").provider.name)
    }

    @Test
    fun `sshj offers exactly each policy's algorithms, in its order`() {
        for (policy in CryptoPolicy.entries) {
            val config = sshjConfig(policy)
            // ML-KEM included: on this JVM and on Android (through Bouncy Castle) sshj can serve it.
            assertEquals(policy.name, policy.keyExchange + "ext-info-c", config.keyExchangeFactories.map { it.name })
            assertEquals(policy.name, policy.ciphers, config.cipherFactories.map { it.name })
            assertEquals(policy.name, policy.macs, config.macFactories.map { it.name })
        }
    }
}
