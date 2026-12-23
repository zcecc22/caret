package xyz.frentzel.caret.ssh.sign

import xyz.frentzel.caret.ssh.port.CryptoPolicy
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.Factory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.sshj.sshjConfig
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec

class SshSignerTest {
    private val data = "session data".toByteArray()

    private fun pairs(): List<KeyPair> {
        CryptoProviders.install()
        fun ec(curve: String) = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()
        return listOf(
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair(),
            ec("secp256r1"), ec("secp384r1"), ec("secp521r1"),
            KeyPairGenerator.getInstance("Ed25519").generateKeyPair(),
        )
    }

    /** sshj's own signature for [algorithm], as an independent check of the blob's encoding. */
    private fun sshjVerifies(public: java.security.PublicKey, algorithm: String, blob: ByteArray): Boolean {
        // sshj's defaults leave SHA-1 ssh-rsa out; nothing to cross-check that one against.
        val verifier = (Factory.Named.Util.create(DefaultConfig().keyAlgorithms, algorithm) ?: return algorithm == "ssh-rsa")
            .newSignature()
        verifier.initVerify(public)
        verifier.update(data)
        return verifier.verify(blob)
    }

    @Test
    fun `every algorithm of every key type signs, and both sshj and Caret verify it`() {
        for (pair in pairs()) {
            val signer = JcaSigner(pair.private, SshPublicKey.of(pair.public))
            for (algorithm in signer.algorithms) {
                val blob = signer.sign(algorithm, data)
                assertTrue(algorithm, verifySshSignature(signer.publicKey, data, blob))
                assertFalse(algorithm, verifySshSignature(signer.publicKey, "other".toByteArray(), blob))
                assertTrue(algorithm, sshjVerifies(Buffer.PlainBuffer(signer.publicKey.blob).readPublicKey(), algorithm, blob))
            }
        }
    }

    @Test
    fun `RSA prefers SHA-512 and keeps SHA-1 last`() {
        assertEquals(listOf(RSA_SHA2_512, RSA_SHA2_256, "ssh-rsa"), signatureAlgorithmsFor("ssh-rsa"))
    }

    @Test
    fun `a signer refuses an algorithm it doesn't have`() {
        val pair = pairs().last()
        val signer = JcaSigner(pair.private, SshPublicKey.of(pair.public))
        assertTrue(runCatching { signer.sign(RSA_SHA2_512, data) }.isFailure)
    }

    @Test
    fun `DER and SSH ECDSA signatures convert both ways`() {
        val der = java.security.Signature.getInstance("SHA256withECDSA").run {
            initSign(pairs()[1].private)
            update(data)
            sign()
        }
        val (r, s) = Der.decode(der)
        assertEquals(r to s, Der.decode(Der.fromSshEcdsa(Der.toSshEcdsa(der))))
    }

    @Test
    fun `sshj keeps its key algorithms and their order`() {
        assertEquals(DefaultConfig().keyAlgorithms.map { it.name }, sshjConfig(CryptoPolicy.MODERN).keyAlgorithms.map { it.name })
    }
}
