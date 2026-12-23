package xyz.frentzel.caret.ssh.sshj

import com.hierynomus.sshj.userauth.certificate.Certificate
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.DisconnectReason
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.common.Message
import net.schmizz.sshj.common.SSHPacket
import net.schmizz.sshj.transport.Transport
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.transport.digest.SHA512
import net.schmizz.sshj.transport.kex.KeyExchange
import net.schmizz.sshj.transport.kex.KeyExchangeBase
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.pqc.crypto.ntruprime.SNTRUPrimeKEMExtractor
import org.bouncycastle.pqc.crypto.ntruprime.SNTRUPrimeKeyGenerationParameters
import org.bouncycastle.pqc.crypto.ntruprime.SNTRUPrimeKeyPairGenerator
import org.bouncycastle.pqc.crypto.ntruprime.SNTRUPrimeParameters
import org.bouncycastle.pqc.crypto.ntruprime.SNTRUPrimePrivateKeyParameters
import org.bouncycastle.pqc.crypto.ntruprime.SNTRUPrimePublicKeyParameters
import java.math.BigInteger
import java.security.SecureRandom

/**
 * `sntrup761x25519-sha512`: Streamlined NTRU Prime 761 combined with X25519, the post-quantum key
 * exchange of OpenSSH 9.0 to 9.8 (its default from 9.0), which most servers run today. sshj only
 * has the newer `mlkem768x25519-sha256`, so without this those servers got a classical exchange.
 *
 * As OpenSSH's `kexsntrup761x25519.c` (draft-josefsson-ntruprime-ssh):
 * - client: Q_C = sntrup761 public key (1158 bytes) ‖ X25519 public key (32);
 * - server: Q_S = sntrup761 ciphertext (1039 bytes) ‖ X25519 public key (32);
 * - K = SHA-512(sntrup761 secret ‖ X25519 secret), sent to the KDF as an SSH string;
 * - H = SHA-512(V_C, V_S, I_C, I_S, K_S, Q_C, Q_S, K).
 *
 * Both halves are Bouncy Castle's lightweight API, so nothing depends on the JCA provider order or
 * on `javax.crypto.KEM` (absent on Android). Proven against the real OpenSSH and MINA's server in
 * LiveServerCryptoTest.
 */
internal class Sntrup761X25519Sha512 : KeyExchangeBase(SHA512()) {
    private lateinit var kemPrivate: SNTRUPrimePrivateKeyParameters
    private lateinit var xPrivate: X25519PrivateKeyParameters
    private lateinit var clientInit: ByteArray
    private lateinit var kEncoded: ByteArray

    override fun init(trans: Transport, V_S: String, V_C: String, I_S: ByteArray, I_C: ByteArray) {
        super.init(trans, V_S, V_C, I_S, I_C)
        digest.init()
        val random = SecureRandom()
        val kem = SNTRUPrimeKeyPairGenerator().apply {
            init(SNTRUPrimeKeyGenerationParameters(random, SNTRUPrimeParameters.sntrup761))
        }.generateKeyPair()
        kemPrivate = kem.private as SNTRUPrimePrivateKeyParameters
        xPrivate = X25519PrivateKeyParameters(random)
        val kemPublic = (kem.public as SNTRUPrimePublicKeyParameters).encoded
        check(kemPublic.size == KEM_PUBLIC_KEY_BYTES) { "sntrup761 public key is ${kemPublic.size} bytes" }
        clientInit = kemPublic + xPrivate.generatePublicKey().encoded
        trans.write(SSHPacket(Message.KEXDH_INIT).putBytes(clientInit))
    }

    override fun next(msg: Message, packet: SSHPacket): Boolean {
        if (msg != Message.KEXDH_31) {
            throw TransportException(DisconnectReason.KEY_EXCHANGE_FAILED, "Unexpected packet: $msg")
        }
        val hostKeyBlob: ByteArray
        val serverReply: ByteArray
        val signature: ByteArray
        try {
            hostKeyBlob = packet.readBytes()
            serverReply = packet.readBytes()
            signature = packet.readBytes()
            hostKey = Buffer.PlainBuffer(hostKeyBlob).readPublicKey()
        } catch (e: Buffer.BufferException) {
            throw TransportException(e)
        }
        if (serverReply.size != CIPHERTEXT_BYTES + X25519_BYTES) {
            throw TransportException(
                DisconnectReason.KEY_EXCHANGE_FAILED,
                "S_REPLY length must be ${CIPHERTEXT_BYTES + X25519_BYTES} bytes but was ${serverReply.size}",
            )
        }
        val kemSecret = SNTRUPrimeKEMExtractor(kemPrivate).extractSecret(serverReply.copyOfRange(0, CIPHERTEXT_BYTES))
        val xSecret = ByteArray(X25519_BYTES)
        xPrivate.generateSecret(X25519PublicKeyParameters(serverReply, CIPHERTEXT_BYTES), xSecret, 0)
        if (xSecret.all { it == 0.toByte() }) {
            throw TransportException(DisconnectReason.KEY_EXCHANGE_FAILED, "X25519 key agreement produced an all-zero shared secret")
        }

        digest.init()
        digest.update(kemSecret, 0, kemSecret.size)
        digest.update(xSecret, 0, xSecret.size)
        kEncoded = digest.digest()
        kemSecret.fill(0)
        xSecret.fill(0)

        val exchange = initializedBuffer()
            .putString(hostKeyBlob)
            .putString(clientInit)
            .putString(serverReply)
            .putString(kEncoded)
        digest.init()
        digest.update(exchange.array(), exchange.rpos(), exchange.available())
        H = digest.digest()

        val verifier = trans.hostKeyAlgorithm.newSignature()
        val key = hostKey
        verifier.initVerify(if (key is Certificate<*>) key.key else key)
        verifier.update(H, 0, H.size)
        if (!verifier.verify(signature)) {
            throw TransportException(DisconnectReason.KEY_EXCHANGE_FAILED, "KeyExchange signature verification failed")
        }
        verifyHostCertificate(trans, key, hostKeyBlob)
        return true
    }

    /** As sshj's own (package-private) KexHostKeyCertificateVerifier, which its other exchanges call. */
    private fun verifyHostCertificate(trans: Transport, key: java.security.PublicKey, blob: ByteArray) {
        if (key !is Certificate<*> || !trans.config.isVerifyHostKeyCertificates) return
        val problem = try {
            KeyType.CertUtils.verifyHostCertificate(blob, key, trans.remoteHost)
        } catch (e: Exception) {
            e.message ?: e.toString()
        }
        if (problem != null) {
            throw TransportException(DisconnectReason.KEY_EXCHANGE_FAILED, "KeyExchange certificate check failed: $problem")
        }
    }

    override fun putSharedSecret(buffer: Buffer.PlainBuffer) {
        buffer.putString(kEncoded)
    }

    override fun getK(): BigInteger = BigInteger(1, kEncoded)

    /** Registered under both names OpenSSH uses for it. */
    class Factory(private val name: String) : net.schmizz.sshj.common.Factory.Named<KeyExchange> {
        override fun create(): KeyExchange = Sntrup761X25519Sha512()

        override fun getName(): String = name
    }

    companion object {
        const val NAME = "sntrup761x25519-sha512"
        const val NAME_OPENSSH = "sntrup761x25519-sha512@openssh.com"
        private const val KEM_PUBLIC_KEY_BYTES = 1158
        private const val CIPHERTEXT_BYTES = 1039
        private const val X25519_BYTES = 32

        fun factories(): List<Factory> = listOf(Factory(NAME), Factory(NAME_OPENSSH))
    }
}

