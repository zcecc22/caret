package xyz.frentzel.caret.ssh

import com.hierynomus.sshj.key.KeyAlgorithms
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Factory
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.signature.Signature
import net.schmizz.sshj.signature.SignatureECDSA
import xyz.frentzel.caret.core.crypto.CryptoProviders
import java.security.PrivateKey
import java.security.PublicKey

private const val ECDSA_P256 = "ecdsa-sha2-nistp256"
private const val SHA256_WITH_ECDSA = "SHA256withECDSA"

/**
 * Signs with a Keystore key, which has no `getS()` and a null `getEncoded()`. sshj's own signature
 * may come from a provider that cannot use such a key (BouncyCastle, when sshj named it for
 * everything). A provider-less [java.security.Signature] defers selection to `initSign`, which skips
 * any provider that rejects the key and lands on AndroidKeyStore.
 */
internal class KeystoreCapableEcdsaSignature : Signature {
    private val stock = SignatureECDSA(SHA256_WITH_ECDSA, ECDSA_P256)
    private val signer = java.security.Signature.getInstance(SHA256_WITH_ECDSA)

    override fun getSignatureName() = ECDSA_P256
    private var verifying = false

    override fun initVerify(publicKey: PublicKey) {
        stock.initVerify(publicKey)
        verifying = true
    }

    override fun initSign(privateKey: PrivateKey) {
        signer.initSign(privateKey)
        verifying = false
    }

    override fun update(data: ByteArray) = if (verifying) stock.update(data) else signer.update(data)
    override fun update(data: ByteArray, off: Int, len: Int) =
        if (verifying) stock.update(data, off, len) else signer.update(data, off, len)
    override fun sign(): ByteArray = signer.sign()
    override fun encode(signature: ByteArray): ByteArray = stock.encode(signature)
    override fun verify(signature: ByteArray): Boolean = stock.verify(signature)
}

private val keystoreCapableEcdsaFactory = object : Factory.Named<Signature> {
    override fun getName() = ECDSA_P256
    override fun create(): Signature = KeystoreCapableEcdsaSignature()
}

internal fun sshConfig() = DefaultConfig().also { CryptoProviders.install() }.apply {
    keyAlgorithms = keyAlgorithms.map {
        if (it.name == ECDSA_P256) {
            KeyAlgorithms.Factory(ECDSA_P256, keystoreCapableEcdsaFactory, KeyType.ECDSA256)
        } else {
            it
        }
    }
}

internal fun newSshClient() = SSHClient(sshConfig())
