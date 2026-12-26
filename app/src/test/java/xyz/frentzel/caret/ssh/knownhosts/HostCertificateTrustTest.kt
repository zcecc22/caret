package xyz.frentzel.caret.ssh.knownhosts

import java.io.File
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.wire.SshCertificate
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader
import xyz.frentzel.caret.ssh.wire.SshWireWriter

/**
 * A `@cert-authority` line trusts a host certificate only when Caret's own checks pass: the CA's
 * signature, the host type, the principal and the validity window. Before, the line matched any
 * certificate that merely named the CA's key, and safety rested on the SSH library checking.
 */
class HostCertificateTrustTest {
    private fun ed25519(): KeyPair {
        CryptoProviders.install()
        return KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    }

    private val ca = ed25519()
    private val caKey = SshPublicKey.of(ca.public)
    private val hostKey = SshPublicKey.of(ed25519().public)
    private val line = KnownHostsEntry.of(MARKER_CERT_AUTHORITY, "*.example.org", caKey)
    private val now = 1_800_000_000L

    /** An Ed25519 host certificate for [hostKey], signed by [signer] but naming [namedCa] as its CA. */
    private fun certificate(
        certType: Int = SshCertificate.HOST,
        principals: List<String> = listOf("db.example.org"),
        validAfter: Long = now - 60,
        validBefore: Long = now + 60,
        signer: KeyPair = ca,
        namedCa: SshPublicKey = caKey,
        criticalOptions: ByteArray = ByteArray(0),
    ): SshPublicKey {
        val type = "ssh-ed25519-cert-v01@openssh.com"
        // An ssh-ed25519 blob is string type, string key; the certificate carries just the key.
        val rawHostKey = SshWireReader(hostKey.blob).run { string(); string() }
        val principalBytes = SshWireWriter().apply { principals.forEach { string(it) } }.bytes()
        val body = SshWireWriter()
            .string(type)
            .string(ByteArray(32) { it.toByte() }) // nonce
            .string(rawHostKey)
            .uint64(7) // serial
            .uint32(certType)
            .string("host-cert")
            .string(principalBytes)
            .uint64(validAfter)
            .uint64(validBefore)
            .string(criticalOptions)
            .string(ByteArray(0)) // extensions
            .string(ByteArray(0)) // reserved
            .string(namedCa.blob)
            .bytes()
        val raw = Signature.getInstance("Ed25519").run {
            initSign(signer.private)
            update(body)
            sign()
        }
        val signature = SshWireWriter().string("ssh-ed25519").string(raw).bytes()
        return SshPublicKey.fromBlob(body + SshWireWriter().string(signature).bytes())
    }

    @Test
    fun `a host certificate the CA signed, for this host, in its window, is trusted`() {
        assertTrue(line.trusts(certificate(), "db.example.org", now))
        assertTrue("host names compare as OpenSSH lowercases them", line.trusts(certificate(), "DB.example.org", now))
        assertTrue("no principals means any host", line.trusts(certificate(principals = emptyList()), "db.example.org", now))
        assertTrue("forever", line.trusts(certificate(validAfter = 0, validBefore = -1L), "db.example.org", now))
    }

    @Test
    fun `a certificate naming the CA but signed by another key is refused`() {
        assertFalse(line.trusts(certificate(signer = ed25519()), "db.example.org", now))
    }

    @Test
    fun `a user certificate is refused as a host key`() {
        assertFalse(line.trusts(certificate(certType = SshCertificate.USER), "db.example.org", now))
    }

    @Test
    fun `a certificate for another host is refused`() {
        assertFalse(line.trusts(certificate(principals = listOf("web.example.org")), "db.example.org", now))
    }

    @Test
    fun `a certificate outside its validity window is refused`() {
        assertFalse("expired", line.trusts(certificate(validBefore = now), "db.example.org", now))
        assertFalse("not yet valid", line.trusts(certificate(validAfter = now + 1), "db.example.org", now))
    }

    @Test
    fun `a certificate with a condition Caret doesn't know is refused`() {
        val options = SshWireWriter().string("source-address").string("10.0.0.0/8").bytes()
        assertFalse(line.trusts(certificate(criticalOptions = options), "db.example.org", now))
    }

    @Test
    fun `a certificate the CA signed with SHA-1 is refused`() {
        assumeTrue("ssh-keygen not installed", File("/usr/bin/ssh-keygen").canExecute())
        val dir = Files.createTempDirectory("hostcert").toFile()
        try {
            fun run(vararg args: String) = check(ProcessBuilder("/usr/bin/ssh-keygen", "-q", *args).directory(dir).start().waitFor() == 0)
            run("-t", "rsa", "-N", "", "-f", "ca")
            run("-t", "ed25519", "-N", "", "-f", "host")
            val entry = KnownHostsEntry.of(MARKER_CERT_AUTHORITY, "*.example.org", SshPublicKey.fromLine(File(dir, "ca.pub").readText())!!)
            fun signedWith(algorithm: String): SshPublicKey {
                run("-s", "ca", "-h", "-I", "host", "-t", algorithm, "-n", "db.example.org", "host.pub")
                return SshPublicKey.fromLine(File(dir, "host-cert.pub").readText())!!
            }
            assertTrue(entry.trusts(signedWith("rsa-sha2-512"), "db.example.org"))
            assertFalse(entry.trusts(signedWith("ssh-rsa"), "db.example.org"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `revoking a certificate revokes the key in it, renewed or bare`() {
        val revoked = KnownHostsEntry.of(MARKER_REVOKED, "db.example.org", certificate())
        assertTrue(revoked.revokes("db.example.org", certificate(validBefore = now + 120)))
        assertTrue(revoked.revokes("db.example.org", hostKey))
        assertFalse(revoked.revokes("db.example.org", SshPublicKey.of(ed25519().public)))
    }

    @Test
    fun `a certificate from another CA is refused`() {
        val other = ed25519()
        assertFalse(line.trusts(certificate(signer = other, namedCa = SshPublicKey.of(other.public)), "db.example.org", now))
    }

    @Test
    fun `a host certificate made by ssh-keygen is trusted`() {
        assumeTrue("ssh-keygen not installed", File("/usr/bin/ssh-keygen").canExecute())
        val dir = Files.createTempDirectory("hostcert").toFile()
        try {
            fun run(vararg args: String) {
                val process = ProcessBuilder("/usr/bin/ssh-keygen", *args).directory(dir).redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) { output }
            }
            run("-q", "-t", "ed25519", "-N", "", "-f", "ca")
            run("-q", "-t", "ecdsa", "-N", "", "-f", "host")
            run("-q", "-s", "ca", "-h", "-I", "host", "-n", "db.example.org", "host.pub")
            val ca = SshPublicKey.fromLine(File(dir, "ca.pub").readText())!!
            val cert = SshPublicKey.fromLine(File(dir, "host-cert.pub").readText())!!
            val entry = KnownHostsEntry.of(MARKER_CERT_AUTHORITY, "*.example.org", ca)
            assertTrue(entry.trusts(cert, "db.example.org"))
            assertFalse(entry.trusts(cert, "web.example.org"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
