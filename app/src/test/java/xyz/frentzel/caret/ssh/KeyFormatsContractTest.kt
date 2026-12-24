package xyz.frentzel.caret.ssh

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
