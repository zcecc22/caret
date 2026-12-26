package xyz.frentzel.caret.core.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalNetworkTest {
    @Test
    fun `knows the addresses and names of the local network`() {
        for (host in listOf("10.1.2.3", "172.16.0.1", "172.31.0.1", "192.168.1.2", "169.254.1.1", "100.64.0.1", "::ffff:192.168.1.2",
            "fe80::1%wlan0", "[fd00::1]", "nas", "nas.local", "NAS.lan.", "router.home.arpa")) assertTrue(host, looksLocal(host))
        for (host in listOf("8.8.8.8", "172.32.0.1", "192.169.1.1", "100.128.0.1", "127.0.0.1", "localhost", "::1", "2001:db8::1",
            "example.com", "")) assertFalse(host, looksLocal(host))
    }
}
