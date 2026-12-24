package xyz.frentzel.caret.ssh.port

import java.security.PrivateKey
import xyz.frentzel.caret.ssh.fido.SkKey
import xyz.frentzel.caret.ssh.wire.SshPublicKey

/** A private key file, decoded. */
sealed interface DecodedKey {
    val publicKey: SshPublicKey

    /** An RSA, ECDSA or Ed25519 key held in software. */
    class Software(val privateKey: PrivateKey, override val publicKey: SshPublicKey) : DecodedKey

    /** An `sk-*` key: the file holds only what the security key needs to find its credential. */
    class SecurityKey(val key: SkKey) : DecodedKey {
        override val publicKey: SshPublicKey get() = key.publicKey
    }
}

/**
 * Reads private key files: OpenSSH (`openssh-key-v1`, bcrypt-encrypted or not), PEM and PKCS#8
 * (encrypted or not), and PuTTY v2/v3. The KDFs and ciphers these need are what a backend brings.
 */
interface KeyFormats {
    /**
     * Throws on a wrong or missing passphrase ([KeyDecryptionFailed]) and on anything that isn't a
     * key file it can read ([UnsupportedKeyFormat]). Neither message may quote the text: it is
     * shown on screen, and can be a Private Key. [text] goes through [keyFileText] first.
     */
    fun decode(text: String, passphrase: String?): DecodedKey
}

/** A key file whose passphrase is wrong or missing. */
class KeyDecryptionFailed(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)

/** Text that isn't a private key file this backend can read. */
class UnsupportedKeyFormat(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)
