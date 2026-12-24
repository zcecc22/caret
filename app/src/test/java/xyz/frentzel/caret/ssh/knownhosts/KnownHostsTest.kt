package xyz.frentzel.caret.ssh.knownhosts

import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.wire.SshPublicKey

class KnownHostsTest {
    private fun key(): SshPublicKey {
        CryptoProviders.install()
        return SshPublicKey.of(KeyPairGenerator.getInstance("Ed25519").generateKeyPair().public)
    }

    @Test
    fun `host strings lowercase and bracket a port other than 22`() {
        assertEquals("example.org", hostString("Example.ORG", 22))
        assertEquals("[example.org]:2222", hostString("example.org", 2222))
    }

    @Test
    fun `patterns match as OpenSSH matches them`() {
        val k = key()
        val entry = KnownHostsEntry.of(null, "*.example.org,!bad.example.org,[10.0.0.?]:2222", k)
        assertTrue(entry.matchesHost("a.example.org"))
        assertFalse(entry.matchesHost("bad.example.org"))
        assertFalse(entry.matchesHost("example.org"))
        assertTrue(entry.matchesHost("[10.0.0.7]:2222"))
        assertFalse(entry.matchesHost("10.0.0.7"))
        assertFalse(KnownHostsEntry.of(null, "!only.negated", k).matchesHost("anything"))
    }

    @Test
    fun `comments, blank and broken lines match nothing and keep their text`() {
        for (line in listOf("# comment", "", "host ssh-ed25519", "host ssh-ed25519 not-base64!!", "host ssh-rsa " + key().line().split(" ")[1])) {
            val entry = KnownHostsEntry.parse(line)
            assertNull(line, entry.key)
            assertEquals(line, entry.line)
            assertFalse(entry.matchesHost("host"))
        }
    }

    @Test
    fun `revoked and CA lines`() {
        val revoked = key()
        val other = key()
        val entry = KnownHostsEntry.of(MARKER_REVOKED, "host", revoked)
        assertTrue(entry.revokes("host", revoked))
        assertFalse(entry.revokes("host", other))
        assertFalse(entry.trusts(revoked, "host"))
        assertEquals(emptyList<String>(), entry.knownTypes())
        val ca = KnownHostsEntry.of(MARKER_CERT_AUTHORITY, "host", revoked)
        assertFalse(ca.trusts(revoked, "host"))
        assertTrue(ca.knownTypes().all { it.endsWith("-cert-v01@openssh.com") })
    }

    @Test
    fun `a file hashed by ssh-keygen -H matches the hosts it names`() {
        assumeTrue("ssh-keygen not installed", File("/usr/bin/ssh-keygen").canExecute())
        val dir = Files.createTempDirectory("kh").toFile()
        try {
            val file = File(dir, "known_hosts")
            val k = key()
            file.writeText("example.org ${k.line()}\n[example.org]:2222 ${k.line()}\n")
            val process = ProcessBuilder("/usr/bin/ssh-keygen", "-H", "-f", file.path).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) { output }
            val entries = readKnownHosts(file).filter { it.key != null }
            assertEquals(2, entries.size)
            assertTrue(entries.all { it.isHashed && it.key == k })
            assertTrue(entries.any { it.matchesHost(hostString("example.org", 22)) })
            assertTrue(entries.any { it.matchesHost(hostString("example.org", 2222)) })
            assertFalse(entries.any { it.matchesHost(hostString("example.com", 22)) })
        } finally {
            dir.deleteRecursively()
        }
    }
}
