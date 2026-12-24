package xyz.frentzel.caret.ssh

import android.util.Log
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.PrivateKey
import java.security.PublicKey
import xyz.frentzel.caret.ssh.fido.FidoSigner
import xyz.frentzel.caret.ssh.fido.SkKey
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.RSA_SHA2_256
import xyz.frentzel.caret.ssh.sign.RSA_SHA2_512
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SSH_RSA
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader
import xyz.frentzel.caret.ssh.wire.SshWireWriter

private const val LOG_TAG = "AgentForwarding"

internal const val MAX_AGENT_FRAME_BYTES = 32 * 1024

private const val FAILURE: Byte = 5
private const val REQUEST_IDENTITIES: Byte = 11
private const val IDENTITIES_ANSWER: Byte = 12
private const val SIGN_REQUEST: Byte = 13
private const val SIGN_RESPONSE: Byte = 14

private const val RSA_SHA2_256_FLAG = 2L
private const val RSA_SHA2_512_FLAG = 4L

/** A fresh array each time: a shared one would be process-wide mutable state handed to callers. */
private fun failurePayload() = byteArrayOf(FAILURE)

/**
 * One key the forwarded agent offers. Holds a signer, never a PEM, so no key file outlives the
 * resolve step. [skKey] is set for a key on a security key, so [boundTo] can give it a signer per
 * connection.
 */
internal class AgentKey(
    val signer: SshSigner,
    val label: String,
    val signApproval: SignApproval? = null,
    val securityKey: SecurityKeyAccess? = null,
    private val skKey: SkKey? = null,
) {
    /** A software key, as tests and callers with a JCA pair build it. */
    constructor(privateKey: PrivateKey, publicKey: PublicKey, label: String, signApproval: SignApproval? = null) :
        this(JcaSigner(privateKey, SshPublicKey.of(publicKey)), label, signApproval)

    val blob: ByteArray get() = signer.publicKey.blob
    val keyType: String get() = signer.publicKey.type

    /**
     * This key as offered on one connection: a security key gets a signer owned by [owner], so
     * ending forwarding cancels a waiting touch, and whose prompt names [host], the side asking.
     * Other keys are returned as they are.
     */
    fun boundTo(owner: Any, host: String): AgentKey {
        val access = securityKey ?: return this
        val key = skKey ?: return this
        return AgentKey(FidoSigner(access.gate, "$label, for the agent on $host", owner, key), label, signApproval, access, key)
    }
}

/** Total: any failure, including malformed input, comes back as `SSH_AGENT_FAILURE`. */
internal fun answerAgentRequest(
    request: ByteArray,
    keys: List<AgentKey>,
    confirm: (AgentKey) -> SignRefusal? = { null },
): ByteArray =
    try {
        when (request.firstOrNull()) {
            REQUEST_IDENTITIES -> identitiesAnswer(keys)
            SIGN_REQUEST -> signResponse(request, keys, confirm)
            else -> failurePayload()
        }
    } catch (e: Exception) {
        Log.d(LOG_TAG, "agent request refused: ${e.javaClass.simpleName}")
        failurePayload()
    }

private fun identitiesAnswer(keys: List<AgentKey>): ByteArray {
    val out = SshWireWriter().byte(IDENTITIES_ANSWER.toInt()).uint32(keys.size)
    keys.forEach { out.string(it.blob).string(it.label) }
    return out.bytes()
}

private fun signResponse(
    request: ByteArray,
    keys: List<AgentKey>,
    confirm: (AgentKey) -> SignRefusal?,
): ByteArray {
    val reader = SshWireReader(request)
    reader.byte()
    val requestedBlob = reader.string()
    // Deliberately any payload, not just userauth requests: remote git commit signing needs it.
    // Restricting it would break that; the per-signature confirmation is the guard instead.
    val data = reader.string()
    val flags = reader.uint32()

    val key = keys.firstOrNull { it.blob.contentEquals(requestedBlob) } ?: return failurePayload()
    val algorithm = signatureAlgorithm(key, flags) ?: return failurePayload()
    if (algorithm !in key.signer.algorithms) return failurePayload()

    if (confirm(key) != null) return failurePayload()

    return SshWireWriter().byte(SIGN_RESPONSE.toInt()).string(key.signer.sign(algorithm, data)).bytes()
}

/** Plain SHA-1 `ssh-rsa` is refused: a server asking for it is steering us to a weaker hash. */
private fun signatureAlgorithm(key: AgentKey, flags: Long): String? {
    if ((flags and (RSA_SHA2_256_FLAG or RSA_SHA2_512_FLAG).inv()) != 0L) return null
    if (key.keyType != SSH_RSA) return if (flags == 0L) key.keyType else null
    return when (flags) {
        RSA_SHA2_256_FLAG -> RSA_SHA2_256
        RSA_SHA2_512_FLAG -> RSA_SHA2_512
        else -> null
    }
}

/** Null on clean EOF between frames. Throws on a bad length or a frame cut short. */
internal fun readAgentFrame(input: InputStream): ByteArray? {
    val first = input.read()
    if (first < 0) return null
    val data = DataInputStream(input)
    val header = ByteArray(4).also { it[0] = first.toByte() }
    data.readFully(header, 1, 3)
    val length = ByteBuffer.wrap(header).int
    // Checked before allocating: the length is attacker-controlled.
    if (length <= 0 || length > MAX_AGENT_FRAME_BYTES) throw IOException("agent frame length $length")
    return ByteArray(length).also { data.readFully(it) }
}

internal fun writeAgentFrame(output: OutputStream, payload: ByteArray) {
    output.write(ByteBuffer.allocate(4 + payload.size).putInt(payload.size).put(payload).array())
    output.flush()
}

/**
 * Blocking. Returns on EOF or after a protocol/IO failure; the caller closes the channel. Throwing
 * here would crash the app from a coroutine nothing supervises, so every [Exception] ends in a
 * best-effort `SSH_AGENT_FAILURE` instead.
 */
internal fun serveAgent(
    input: InputStream,
    output: OutputStream,
    keys: List<AgentKey>,
    confirm: (AgentKey) -> SignRefusal? = { null },
) {
    try {
        while (true) {
            val request = readAgentFrame(input) ?: return
            writeAgentFrame(output, answerAgentRequest(request, keys, confirm))
        }
    } catch (e: Exception) {
        if (e !is EOFException) Log.d(LOG_TAG, "agent channel ended: ${e.javaClass.simpleName}")
        runCatching { writeAgentFrame(output, failurePayload()) }
    }
}
