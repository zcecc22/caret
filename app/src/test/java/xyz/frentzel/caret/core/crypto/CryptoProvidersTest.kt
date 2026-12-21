package xyz.frentzel.caret.core.crypto

import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.common.SecurityUtils
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Security
import java.security.Signature
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac

/**
 * The JVM's own providers stand in for Android's platform ones here; the real check is the
 * instrumented `CryptoProvidersDeviceTest`.
 */
class CryptoProvidersTest {
    @Before
    fun install() = CryptoProviders.install()

    @Test
    fun bouncyCastleIsLastAndThePinnedSubsetFirst() {
        val names = Security.getProviders().map { it.name }
        assertEquals(CryptoProviders.PINNED_NAME, names.first())
        assertEquals(BouncyCastleProvider.PROVIDER_NAME, names.last())
        assertEquals(1, names.count { it == BouncyCastleProvider.PROVIDER_NAME })
    }

    @Test
    fun installingTwiceChangesNothing() {
        val before = Security.getProviders().map { it.name }
        CryptoProviders.install()
        assertEquals(before, Security.getProviders().map { it.name })
    }

    @Test
    fun sshjLooksProvidersUpInJcaOrder() {
        assertNull(SecurityUtils.getSecurityProvider())
        assertEquals(CryptoProviders.PINNED_NAME, SecurityUtils.getSignature("Ed25519").provider.name)
    }

    @Test
    fun mainstreamAlgorithmsComeFromThePlatform() {
        val providers =
            mapOf(
                "SHA-256" to MessageDigest.getInstance("SHA-256").provider,
                "HmacSHA256" to Mac.getInstance("HmacSHA256").provider,
                "AES/CTR" to Cipher.getInstance("AES/CTR/NoPadding").provider,
                "AES/GCM" to Cipher.getInstance("AES/GCM/NoPadding").provider,
                "EC" to KeyFactory.getInstance("EC").provider,
                "RSA" to KeyPairGenerator.getInstance("RSA").provider,
                "ECDH" to KeyAgreement.getInstance("ECDH").provider,
                "SHA256withECDSA" to Signature.getInstance("SHA256withECDSA").provider,
                "SecureRandom" to SecureRandom().provider,
            )
        for ((algorithm, provider) in providers) {
            assertNotEquals(algorithm, BouncyCastleProvider.PROVIDER_NAME, provider.name)
            assertNotEquals(algorithm, CryptoProviders.PINNED_NAME, provider.name)
        }
    }

    @Test
    fun ed25519AndX25519ComeFromBouncyCastleAndSshjCanEncodeTheKeys() {
        for ((type, algorithms) in CryptoProviders.PINNED) {
            for (algorithm in algorithms) {
                val provider =
                    when (type) {
                        "KeyFactory" -> KeyFactory.getInstance(algorithm).provider
                        "KeyPairGenerator" -> KeyPairGenerator.getInstance(algorithm).provider
                        "Signature" -> Signature.getInstance(algorithm).provider
                        else -> KeyAgreement.getInstance(algorithm).provider
                    }
                assertEquals("$type $algorithm", CryptoProviders.PINNED_NAME, provider.name)
            }
        }
        val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().public
        assertEquals(KeyType.ED25519, KeyType.fromKey(key))
        Buffer.PlainBuffer().putPublicKey(key)
    }
}
