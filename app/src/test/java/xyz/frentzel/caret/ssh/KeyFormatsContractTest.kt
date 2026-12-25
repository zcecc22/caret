package xyz.frentzel.caret.ssh

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.fido.SK_ECDSA
import xyz.frentzel.caret.ssh.fido.SK_ED25519
import xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator
import xyz.frentzel.caret.ssh.port.DecodedKey
import xyz.frentzel.caret.ssh.port.KeyDecryptionFailed
import xyz.frentzel.caret.ssh.port.UnsupportedKeyFormat
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.verifySshSignature
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.EachBackend

private const val SSH_KEYGEN = "/usr/bin/ssh-keygen"

/**
 * What every backend's [xyz.frentzel.caret.ssh.port.KeyFormats] must do with the key files Caret
 * imports: the same public key out, a private key that signs for it, and the same two failures.
 */
@RunWith(Parameterized::class)
class KeyFormatsContractTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val dir = TemporaryFolder()

    private fun assertDecodes(text: String, passphrase: String?, publicKeyLine: String) {
        val decoded = backend.keyFormats.decode(text, passphrase) as DecodedKey.Software
        val expected = checkNotNull(SshPublicKey.fromLine(publicKeyLine))
        assertEquals(expected, decoded.publicKey)
        val signer = JcaSigner(decoded.privateKey, decoded.publicKey)
        val data = "contract".toByteArray()
        assertEquals(true, verifySshSignature(expected, data, signer.sign(signer.algorithms.first(), data)))
    }

    @Test
    fun `every key Caret generates decodes to its own public key`() {
        for (algorithm in GeneratedKeyAlgorithm.entries) {
            val key = generateKeyPair(algorithm, "test")
            assertDecodes(key.privateKeyPem, null, key.publicKeyLine)
        }
    }

    @Test
    fun `PuTTY files, v2 and v3, plain and encrypted, decode`() {
        val pair = PuttyKeyFixtures.rsaKeyPair()
        val line = opensshPublicKeyLine(pair.public)
        for (version in listOf(2, 3)) {
            assertDecodes(PuttyKeyFixtures.ppk(pair, version), null, line)
            assertDecodes(PuttyKeyFixtures.ppk(pair, version, passphrase = "right"), "right", line)
        }
    }

    @Test
    fun `a wrong or missing passphrase is KeyDecryptionFailed`() {
        val ppk = PuttyKeyFixtures.ppk(PuttyKeyFixtures.rsaKeyPair(), version = 3, passphrase = "right")
        assertThrows(KeyDecryptionFailed::class.java) { backend.keyFormats.decode(ppk, "wrong") }
        assertThrows(KeyDecryptionFailed::class.java) { backend.keyFormats.decode(ppk, null) }
    }

    @Test
    fun `text that is no key file is UnsupportedKeyFormat`() {
        assertThrows(UnsupportedKeyFormat::class.java) { backend.keyFormats.decode("hello", null) }
    }

    @Test
    fun `encrypted keys ssh-keygen writes decode, and refuse a wrong passphrase`() {
        assumeTrue("no ssh-keygen", File(SSH_KEYGEN).canExecute())
        for ((type, format) in listOf("ed25519" to "RFC4716", "ecdsa" to "RFC4716", "rsa" to "PEM", "rsa" to "PKCS8")) {
            val file = File(dir.root, "id_${type}_$format")
            val keygen = ProcessBuilder(SSH_KEYGEN, "-q", "-t", type, "-m", format, "-N", "secret", "-C", "test", "-f", file.path)
                .redirectErrorStream(true).start()
            check(keygen.waitFor() == 0) { keygen.inputStream.bufferedReader().readText() }
            val text = file.readText()
            assertDecodes(text, "secret", File("${file.path}.pub").readText())
            assertThrows("$type $format", KeyDecryptionFailed::class.java) { backend.keyFormats.decode(text, "wrong") }
            file.delete()
            File("${file.path}.pub").delete()
        }
    }

    /** The old PEM format can't tell a wrong passphrase for sure: one in 256 decrypts to garbage that looks padded. */
    @Test
    fun `no wrong passphrase for an old PEM key looks like a damaged file`() {
        assumeTrue("no ssh-keygen", File(SSH_KEYGEN).canExecute())
        val file = File(dir.root, "id_rsa")
        val keygen = ProcessBuilder(SSH_KEYGEN, "-q", "-t", "rsa", "-m", "PEM", "-N", "secret", "-f", file.path).redirectErrorStream(true).start()
        check(keygen.waitFor() == 0)
        val text = file.readText()
        for (attempt in 1..1_000) {
            assertThrows("wrong$attempt", KeyDecryptionFailed::class.java) { backend.keyFormats.decode(text, "wrong$attempt") }
        }
    }

    @Test
    fun `a key pasted with a BOM, spaces, text around it or its line breaks lost still decodes`() {
        for (algorithm in GeneratedKeyAlgorithm.entries) {
            val key = generateKeyPair(algorithm, "test")
            val pem = key.privateKeyPem
            val pastes = listOf(
                "\uFEFF$pem",
                "\n\n  $pem",
                pem.lines().joinToString("\r\n") { "  $it  " },
                pem.replace("\n", " "),
                "Here is the key:\n$pem\nBye",
                "-----BEGIN EC PARAMETERS-----\nBggqhkjOPQMBBw==\n-----END EC PARAMETERS-----\n$pem",
            )
            for (paste in pastes) assertDecodes(paste, null, key.publicKeyLine)
        }
    }

    @Test
    fun `an encrypted PEM with its headers survives indenting`() {
        assumeTrue("no ssh-keygen", File(SSH_KEYGEN).canExecute())
        val file = File(dir.root, "id_indented")
        val keygen = ProcessBuilder(SSH_KEYGEN, "-q", "-t", "rsa", "-m", "PEM", "-N", "secret", "-f", file.path)
            .redirectErrorStream(true).start()
        check(keygen.waitFor() == 0) { keygen.inputStream.bufferedReader().readText() }
        val indented = file.readText().lines().joinToString("\n") { "  $it" }
        assertDecodes(indented, "secret", File("${file.path}.pub").readText())
    }

    @Test
    fun `a damaged key file is UnsupportedKeyFormat, and never quotes the key`() {
        for (algorithm in GeneratedKeyAlgorithm.entries) {
            val pem = generateKeyPair(algorithm, "test").privateKeyPem.trim()
            val body = pem.lines().drop(1).dropLast(1).joinToString("")
            val damaged = listOf(
                pem.take(pem.length / 2),
                pem.lines().first() + body,
                pem.replace(body.take(20), "AAAAAAAAAAAAAAAAAAAA"),
                pem.lines().first() + "\n" + "!".repeat(64) + "\n" + pem.lines().last(),
            )
            for (text in damaged) {
                val error = assertThrows(UnsupportedKeyFormat::class.java) { backend.keyFormats.decode(text, null) }
                assertFalse("${error.message}", body.chunked(12).any { it in error.message.orEmpty() })
            }
        }
    }

    @Test
    fun `a security key file decodes to its handle and flags`() {
        val authenticator = SoftwareAuthenticator()
        for (credential in listOf(authenticator.create(SK_ED25519), authenticator.create(SK_ECDSA, uvRequired = true))) {
            val key = (backend.keyFormats.decode(credential.keyFile(), null) as DecodedKey.SecurityKey).key
            val expected = credential.skKey()
            assertEquals(credential.type, expected.publicKey, key.publicKey)
            assertArrayEquals(credential.type, expected.keyHandle, key.keyHandle)
            assertEquals(credential.type, expected.flags, key.flags)
        }
    }
}
