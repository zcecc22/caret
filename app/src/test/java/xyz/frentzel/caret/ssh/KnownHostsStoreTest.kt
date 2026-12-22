package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.knownhosts.KnownHostsEntry
import xyz.frentzel.caret.ssh.knownhosts.MARKER_CERT_AUTHORITY
import xyz.frentzel.caret.ssh.knownhosts.MARKER_REVOKED
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.security.PublicKey

class KnownHostsStoreTest {

    private fun rsaKey(): PublicKey =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public

    @Test
    fun `list surfaces plain, revoked, cert-authority and hashed rows, remove drops only the targeted row`() {
        val file = File.createTempFile("known_hosts", "").apply { deleteOnExit() }
        val hostAKey = rsaKey()
        val hostBKey = rsaKey()
        val revokedKey = rsaKey()
        val caKey = rsaKey()
        val hashedKey = rsaKey()

        val hostALine = knownHostsLine(null, "hosta", hostAKey)
        val hostBLine = knownHostsLine(null, "hostb", hostBKey)
        val revokedLine = knownHostsLine(MARKER_REVOKED, "hostc", revokedKey)
        val caLine = knownHostsLine(MARKER_CERT_AUTHORITY, "hostd", caKey)
        val hashedLine = knownHostsLine(null, "|1|c2FsdA==|aGFzaA==", hashedKey)
        file.writeText("$hostALine\n$hostBLine\n$revokedLine\n$caLine\n$hashedLine\n")

        val rows = listKnownHosts(file)
        assertEquals(5, rows.size)
        assertTrue(rows.any { it.hostDisplay == "hosta" && it.marker == null })
        assertTrue(rows.any { it.hostDisplay == "hostb" && it.marker == null })
        assertTrue(rows.any { it.hostDisplay == "hostc" && it.marker == "@revoked" })
        assertTrue(rows.any { it.hostDisplay == "hostd" && it.marker == "@cert-authority" })
        assertTrue(rows.any { it.hostDisplay == "hashed host" && it.marker == null })
        rows.forEach { assertTrue(it.fingerprint.startsWith("SHA256:")) }

        assertTrue(removeKnownHost(file, hostALine))
        assertFalse(removeKnownHost(file, hostALine))

        val remaining = file.readLines()
        assertEquals(4, remaining.size)
        assertEquals(hostBLine, remaining[0])
        assertEquals(revokedLine, remaining[1])
        assertEquals(caLine, remaining[2])
        assertEquals(hashedLine, remaining[3])
        assertNull(listKnownHosts(file).firstOrNull { it.hostDisplay == "hosta" })
    }
}

/** A known_hosts line in OpenSSH's shape, for test fixtures. */
internal fun knownHostsLine(marker: String?, host: String, key: PublicKey): String =
    KnownHostsEntry.of(marker, host, SshPublicKey.of(key)).line
