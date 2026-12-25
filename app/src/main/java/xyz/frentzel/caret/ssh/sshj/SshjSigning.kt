package xyz.frentzel.caret.ssh.sshj

import com.hierynomus.sshj.key.KeyAlgorithm
import com.hierynomus.sshj.key.KeyAlgorithms
import java.io.ByteArrayOutputStream
import java.security.PrivateKey
import java.security.PublicKey
import net.schmizz.sshj.Config
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.Factory
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.common.SSHPacket
import net.schmizz.sshj.common.SSHRuntimeException
import net.schmizz.sshj.signature.Signature
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import net.schmizz.sshj.userauth.method.AuthMethod
import net.schmizz.sshj.userauth.method.AuthPublickey
import xyz.frentzel.caret.ssh.sign.SshSigner

/**
 * Hands a Caret [SshSigner] to sshj without giving sshj a private key: sshj picks the algorithm as it
 * always does (its key algorithms, reordered by the server's `server-sig-algs`), and the signature
 * that algorithm creates asks the signer instead of signing itself.
 */
internal fun SshSigner.asAuthMethod(): AuthMethod = SignerAuthPublickey(this)

/**
 * sshj's public key auth, except that the key goes on the wire as the signer's own blob. sshj would
 * re-encode it from its parsed fields, and for a certificate that is not byte for byte what the CA
 * signed (it keeps validity as milliseconds, among others), so the server rejects the certificate.
 */
private class SignerAuthPublickey(signer: SshSigner) : AuthPublickey(SignerKeyProvider(signer)) {
    private val blob = signer.publicKey.blob
    private val ownAlgorithm = if (signer.isSecurityKeyCertificate) SecurityKeyCertificateAlgorithm(signer.algorithms.single()) else null

    override fun getPublicKeyAlgorithm(keyType: KeyType): KeyAlgorithm? = ownAlgorithm ?: super.getPublicKeyAlgorithm(keyType)

    override fun putPubKey(reqBuf: SSHPacket): SSHPacket {
        val keyType = kProv.type
        val algorithm = getPublicKeyAlgorithm(keyType) ?: throw UserAuthException("No KeyAlgorithm configured for key $keyType")
        return reqBuf.putString(algorithm.keyAlgorithm).putString(blob)
    }
}

private val SshSigner.isSecurityKeyCertificate: Boolean get() = publicKey.certificate?.key?.isSecurityKey == true

/**
 * sshj has no type for a security key's certificate, and needs none: there is one algorithm to
 * offer, the key goes on the wire as Caret's blob, and Caret's signer makes the whole signature.
 */
private class SecurityKeyCertificateAlgorithm(private val name: String) : KeyAlgorithm {
    override fun getKeyAlgorithm(): String = name

    override fun getKeyFormat(): KeyType = KeyType.UNKNOWN

    override fun newSignature(): Signature = SignerSignature(name, KeyAlgorithms.SkSSHEd25519().create().newSignature())

    override fun readPubKeyFromBuffer(buf: Buffer<*>): PublicKey = throw UnsupportedOperationException(name)

    override fun putPubKeyIntoBuffer(pk: PublicKey, buf: Buffer<*>): Unit = throw UnsupportedOperationException(name)
}

private class SignerKeyProvider(private val signer: SshSigner) : KeyProvider {
    // Of a security key's certificate, the certified key: sshj reads that one, and only asks its type.
    private val public: PublicKey = Buffer.PlainBuffer(
        (signer.publicKey.takeUnless { signer.isSecurityKeyCertificate } ?: signer.publicKey.certificate!!.key).blob,
    ).readPublicKey()

    override fun getPrivate(): PrivateKey = SignerPrivateKey(signer)

    override fun getPublic(): PublicKey = public

    override fun getType(): KeyType = KeyType.fromKey(public)
}

/** Carries the signer to [SignerSignature]; it holds no key material. */
private class SignerPrivateKey(val signer: SshSigner) : PrivateKey {
    override fun getAlgorithm() = "CaretSshSigner"

    override fun getFormat(): String? = null

    override fun getEncoded(): ByteArray? = null
}

/** Every key algorithm's signature, made to delegate to a [SshSigner] when sshj passes one in. */
internal fun Config.signWithSshSigners() {
    keyAlgorithms = keyAlgorithms.map { factory ->
        val algorithm = factory as? KeyAlgorithms.Factory ?: return@map factory
        KeyAlgorithms.Factory(algorithm.name, SignerSignatureFactory(algorithm), algorithm.keyType)
    }
}

private class SignerSignatureFactory(private val algorithm: KeyAlgorithms.Factory) : Factory.Named<Signature> {
    override fun getName(): String = algorithm.name

    override fun create(): Signature = SignerSignature(algorithm.name, algorithm.create().newSignature())
}

/**
 * Verifying (host keys) and keys that aren't signers go to sshj's own [stock] signature. For a
 * signer, the data is collected and [SshSigner.sign] returns the whole signature blob, which sshj
 * writes as is ([isSignaturePreEncoded]). A failure is rethrown as [SSHRuntimeException], which sshj
 * turns into a failed auth attempt with the cause kept, rather than a dead transport.
 */
private class SignerSignature(private val algorithmName: String, private val stock: Signature) : Signature {
    private var signer: SshSigner? = null
    private val data = ByteArrayOutputStream()

    override fun getSignatureName(): String = stock.signatureName

    override fun initVerify(pubkey: PublicKey) {
        signer = null
        stock.initVerify(pubkey)
    }

    override fun initSign(prvkey: PrivateKey) {
        if (prvkey is SignerPrivateKey) {
            signer = prvkey.signer
            data.reset()
        } else {
            signer = null
            stock.initSign(prvkey)
        }
    }

    override fun update(H: ByteArray) = update(H, 0, H.size)

    override fun update(H: ByteArray, off: Int, len: Int) {
        if (signer != null) data.write(H, off, len) else stock.update(H, off, len)
    }

    override fun sign(): ByteArray {
        val current = signer ?: return stock.sign()
        return try {
            current.sign(algorithmName, data.toByteArray())
        } catch (e: Exception) {
            throw SSHRuntimeException(e)
        }
    }

    override fun encode(signature: ByteArray): ByteArray = if (signer != null) signature else stock.encode(signature)

    override fun verify(sig: ByteArray): Boolean = stock.verify(sig)

    override fun isSignaturePreEncoded(): Boolean = signer != null || stock.isSignaturePreEncoded
}
