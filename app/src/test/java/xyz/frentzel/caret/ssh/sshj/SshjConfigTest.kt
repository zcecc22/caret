package xyz.frentzel.caret.ssh.sshj

import net.schmizz.sshj.common.SecurityUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CryptoProviders

class SshjConfigTest {
    @Test
    fun `sshj looks providers up in JCA order, once its config is built`() {
        sshjConfig()
        assertNull(SecurityUtils.getSecurityProvider())
        assertEquals(CryptoProviders.PINNED_NAME, SecurityUtils.getSignature("Ed25519").provider.name)
    }
}
