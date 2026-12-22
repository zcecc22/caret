package xyz.frentzel.caret.ssh.wire

import net.schmizz.sshj.common.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.KeyImportCertificateTest
import xyz.frentzel.caret.ssh.fido.SK_ECDSA
import xyz.frentzel.caret.ssh.fido.SK_ED25519
import xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator
import xyz.frentzel.caret.ssh.opensshPublicKeyLine
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.TimeUnit

class SshPublicKeyTest {
    private fun keyPairs(): Map<String, KeyPair> {
        CryptoProviders.install()
        fun ec(curve: String) = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()
        return mapOf(
            SSH_RSA to KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair(),
            ECDSA_NISTP256 to ec("secp256r1"),
            ECDSA_NISTP384 to ec("secp384r1"),
            ECDSA_NISTP521 to ec("secp521r1"),
            SSH_ED25519 to KeyPairGenerator.getInstance("Ed25519").generateKeyPair(),
        )
    }

    @Test
    fun `JCA keys encode exactly as sshj encodes them, and decode back`() {
        for ((type, pair) in keyPairs()) {
            val key = SshPublicKey.of(pair.public)
            assertEquals(type, key.type)
            assertArrayEquals(type, Buffer.PlainBuffer().putPublicKey(pair.public).compactData, key.blob)
            assertArrayEquals(type, pair.public.encoded, key.toJca().encoded)
            assertEquals(key, SshPublicKey.fromLine(key.line("c")))
        }
    }

    @Test
    fun `security keys and certificates parse, with their inner key`() {
        for (type in listOf(SK_ED25519, SK_ECDSA)) {
            val line = SoftwareAuthenticator().create(type = type).publicKeyLine()
            val key = checkNotNull(SshPublicKey.fromLine(line))
            assertTrue(key.isSecurityKey)
            assertEquals(type, key.keyType)
        }
        val pairs = keyPairs()
        val subject = opensshPublicKeyLine(pairs.getValue(ECDSA_NISTP256).public)
        val ca = pairs.getValue(SSH_ED25519)
        val certLine = KeyImportCertificateTest().signCertificate(subject, opensshPublicKeyLine(ca.public), ca.private)
        val cert = checkNotNull(SshPublicKey.fromLine(certLine))
        assertTrue(cert.isCertificate)
        assertEquals(ECDSA_NISTP256, cert.keyType)
        val parsed = checkNotNull(cert.certificate)
        assertEquals(SshPublicKey.fromLine(subject), parsed.key)
        assertEquals(SshPublicKey.of(ca.public), parsed.signatureKey)
        assertEquals("caret-test-cert", parsed.keyId)
        assertTrue(parsed.isUserCertificate)
        assertEquals(1L, parsed.serial)
    }

    @Test
    fun `malformed and mismatched lines are refused`() {
        val good = SshPublicKey.of(keyPairs().getValue(SSH_ED25519).public)
        assertNull(SshPublicKey.fromLine(""))
        assertNull(SshPublicKey.fromLine("ssh-ed25519"))
        assertNull(SshPublicKey.fromLine("ssh-ed25519 not-base64!!"))
        assertNull(SshPublicKey.fromLine("ssh-rsa " + good.line().split(" ")[1]))
        assertNull(SshPublicKey.fromBlobOrNull(good.blob + byteArrayOf(0)))
        assertNull(SshPublicKey.fromBlobOrNull(good.blob.copyOf(good.blob.size - 1)))
        assertFalse(SshPublicKey.fromLine(good.line())!!.isCertificate)
    }

    @Test
    fun `mpint follows RFC 4251, zero and sign bit included`() {
        assertArrayEquals(byteArrayOf(0, 0, 0, 0), SshWireWriter().mpint(BigInteger.ZERO).bytes())
        assertEquals(BigInteger.ZERO, SshWireReader(byteArrayOf(0, 0, 0, 0)).mpint())
        for (value in listOf(BigInteger.ONE, BigInteger.valueOf(0x80), BigInteger.valueOf(-1), BigInteger("9a378f9b2e332a7", 16))) {
            val bytes = SshWireWriter().mpint(value).bytes()
            assertArrayEquals(Buffer.PlainBuffer().putMPInt(value).compactData, bytes)
            assertEquals(value, SshWireReader(bytes).mpint())
        }
    }

    @Test
    fun `fingerprints match ssh-keygen for keys it generated`() {
        assumeTrue("ssh-keygen not installed", File("/usr/bin/ssh-keygen").canExecute())
        val dir = Files.createTempDirectory("keygen").toFile()
        try {
            for ((type, bits) in listOf("rsa" to "2048", "ecdsa" to "384", "ed25519" to "256")) {
                val file = File(dir, "id_$type")
                run("/usr/bin/ssh-keygen", "-q", "-t", type, "-b", bits, "-N", "", "-f", file.path)
                val line = File("${file.path}.pub").readText()
                val key = checkNotNull(SshPublicKey.fromLine(line)) { line }
                val expected = run("/usr/bin/ssh-keygen", "-l", "-E", "sha256", "-f", "${file.path}.pub").split(" ")[1]
                assertEquals(type, expected, key.sha256Fingerprint)
                assertEquals(line.trim().split(" ").take(2), key.line().split(" "))
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun run(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(30, TimeUnit.SECONDS) && process.exitValue() == 0) { output }
        return output
    }
}
