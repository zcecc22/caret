package xyz.frentzel.caret.feature.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PastedAddressTest {
    private fun assertReads(text: String, hostname: String, port: String? = null, username: String? = null) =
        assertEquals(text, PastedAddress(hostname, port, username), parsePastedAddress(text))

    @Test
    fun `reads commands, URLs and addresses`() {
        assertReads("ssh alice@nas.local", "nas.local", username = "alice")
        assertReads("  SSH alice@nas.local -p 2222\n", "nas.local", "2222", "alice")
        assertReads("ssh -p2222 -l alice nas", "nas", "2222", "alice")
        assertReads("ssh -l bob alice@nas", "nas", username = "alice")
        assertReads("ssh -i ~/.ssh/key.pem ubuntu@ec2-1-2-3-4.compute.amazonaws.com", "ec2-1-2-3-4.compute.amazonaws.com", username = "ubuntu")
        assertReads("ssh://alice@nas:2222/", "nas", "2222", "alice")
        assertReads("ssh -p 23 ssh://nas:2222", "nas", "23")
        assertReads("alice@nas:2222", "nas", "2222", "alice")
        assertReads("alice@corp@nas", "nas", username = "alice@corp")
        assertReads("nas.local", "nas.local")
        assertReads("ssh", "ssh")
    }

    @Test
    fun `reads IPv6 addresses`() {
        assertReads("fe80::1%wlan0", "fe80::1%wlan0")
        assertReads("ssh alice@2001:db8::1", "2001:db8::1", username = "alice")
        assertReads("[2001:db8::1]:2222", "2001:db8::1", "2222")
        assertReads("ssh://[::1]", "::1")
    }

    @Test
    fun `what it can't take over whole, it doesn't read`() {
        for (text in listOf(
            "", "ssh -p", "ssh -p 0 nas", "ssh -p 99999 nas", "ssh -J bastion nas", "ssh -o Port=23 nas", "ssh nas uptime",
            "ssh -oProxyCommand=evil nas", "alice@", "git@github.com:zcecc22/caret.git", "https://nas", "ssh://alice:secret@nas", "two words",
        )) assertNull(text, parsePastedAddress(text))
    }

    @Test
    fun `knows what can't be a Hostname`() {
        for (good in listOf("", "nas", " nas ", "10.0.0.1", "[::1]", "fe80::1%wlan0")) assertTrue(good, isHostname(good))
        for (bad in listOf("alice@nas", "ssh nas", "ssh://nas")) assertFalse(bad, isHostname(bad))
    }
}
