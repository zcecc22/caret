package xyz.frentzel.caret.ssh

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Security
import java.security.spec.ECGenParameterSpec
import net.schmizz.sshj.signature.SignatureECDSA
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Why Caret signs through [xyz.frentzel.caret.ssh.sign.JcaSigner] and not sshj's own signatures: a
 * Keystore key works only with the Keystore's provider, and sshj asks Bouncy Castle when that is
 * first in line.
 */
@RunWith(AndroidJUnit4::class)
class KeystoreSigningTest {

    @Test
    fun keystoreKey_signsThroughJcaSigner_withBouncyCastleFirst() {
        Security.removeProvider("BC")
        Security.insertProviderAt(org.bouncycastle.jce.provider.BouncyCastleProvider(), 1)
        val alias = "signing_${System.nanoTime()}"
        try {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            generator.initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build(),
            )
            generator.generateKeyPair()
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val privateKey = store.getKey(alias, null) as java.security.PrivateKey
            val publicKey = store.getCertificate(alias).publicKey
            val message = "data".toByteArray()

            assertThrows(Exception::class.java) {
                SignatureECDSA("SHA256withECDSA", "ecdsa-sha2-nistp256").apply { initSign(privateKey); update(message); sign() }
            }

            val blob = xyz.frentzel.caret.ssh.sign.JcaSigner(privateKey, xyz.frentzel.caret.ssh.wire.SshPublicKey.of(publicKey))
                .sign("ecdsa-sha2-nistp256", message)

            val verifier = SignatureECDSA("SHA256withECDSA", "ecdsa-sha2-nistp256")
            verifier.initVerify(publicKey)
            verifier.update(message)
            assertTrue(verifier.verify(blob))
        } finally {
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        }
    }
}
