package xyz.frentzel.caret.core.crypto

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.schmizz.sshj.common.KeyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac

/**
 * Which provider serves each algorithm sshj negotiates, on the device's real platform providers.
 * Logged under the tag `CryptoProviders`: `adb logcat -s CryptoProviders`.
 */
@RunWith(AndroidJUnit4::class)
class CryptoProvidersDeviceTest {
    @Before
    fun install() = CryptoProviders.install()

    /** The platform has these on every supported version; BouncyCastle must not serve them. */
    private val platform: Map<String, () -> String> =
        mapOf(
            "MessageDigest SHA-256" to { MessageDigest.getInstance("SHA-256").provider.name },
            "MessageDigest SHA-512" to { MessageDigest.getInstance("SHA-512").provider.name },
            "Mac HmacSHA256" to { Mac.getInstance("HmacSHA256").provider.name },
            "Mac HmacSHA512" to { Mac.getInstance("HmacSHA512").provider.name },
            "Cipher AES/CTR/NoPadding" to { Cipher.getInstance("AES/CTR/NoPadding").provider.name },
            "Cipher AES/GCM/NoPadding" to { Cipher.getInstance("AES/GCM/NoPadding").provider.name },
            "KeyFactory RSA" to { KeyFactory.getInstance("RSA").provider.name },
            "KeyFactory EC" to { KeyFactory.getInstance("EC").provider.name },
            "KeyPairGenerator EC" to { KeyPairGenerator.getInstance("EC").provider.name },
            "KeyAgreement ECDH" to { KeyAgreement.getInstance("ECDH").provider.name },
            "Signature SHA256withRSA" to { Signature.getInstance("SHA256withRSA").provider.name },
            "Signature SHA512withRSA" to { Signature.getInstance("SHA512withRSA").provider.name },
            "Signature SHA256withECDSA" to { Signature.getInstance("SHA256withECDSA").provider.name },
            "SecureRandom" to { SecureRandom().provider.name },
        )

    @Test
    fun thePlatformServesWhatItHas() {
        for ((algorithm, provider) in platform) {
            val name = provider()
            Log.i(TAG, "$algorithm -> $name")
            assertNotEquals(algorithm, "BC", name)
            assertNotEquals(algorithm, CryptoProviders.PINNED_NAME, name)
        }
    }

    @Test
    fun bouncyCastleServesOnlyThePinnedAndTheMissing() {
        // sshj's chacha20-poly1305@openssh.com: no platform provider has these names.
        Log.i(TAG, "Cipher CHACHA -> ${Cipher.getInstance("CHACHA").provider.name}")
        Log.i(TAG, "Mac POLY1305 -> ${Mac.getInstance("POLY1305").provider.name}")
        assertEquals(CryptoProviders.PINNED_NAME, KeyPairGenerator.getInstance("Ed25519").provider.name)
        assertEquals(CryptoProviders.PINNED_NAME, KeyAgreement.getInstance("X25519").provider.name)
        val key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().public
        assertEquals(KeyType.ED25519, KeyType.fromKey(key))
    }

    private companion object {
        const val TAG = "CryptoProviders"
    }
}
