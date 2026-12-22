package xyz.frentzel.caret.ssh.fido

import com.yubico.yubikit.core.application.CommandException
import com.yubico.yubikit.core.application.CommandState
import com.yubico.yubikit.core.fido.CtapException
import com.yubico.yubikit.fido.ctap.ClientPin
import com.yubico.yubikit.fido.ctap.CredentialManagement
import com.yubico.yubikit.fido.ctap.Ctap2Session
import com.yubico.yubikit.fido.ctap.PinUvAuthProtocol
import com.yubico.yubikit.fido.ctap.PinUvAuthProtocolV1
import com.yubico.yubikit.fido.ctap.PinUvAuthProtocolV2
private const val PIN_PROTOCOL_V2 = 2

/**
 * [Authenticator] over yubikit's CTAP2 session, for a key on USB or NFC. Closing the session closes
 * its connection; [onClose] runs after, to stop discovery.
 */
internal class YubiKitAuthenticator(
    private val session: Ctap2Session,
    private val onClose: () -> Unit,
) : Authenticator {
    private val info = session.cachedInfo
    private val protocol: PinUvAuthProtocol =
        if (PIN_PROTOCOL_V2 in info.pinUvAuthProtocols) PinUvAuthProtocolV2() else PinUvAuthProtocolV1()
    private val clientPin by lazy { ClientPin(session, protocol) }

    @Volatile private var state = CommandState()

    override val pinIsSet: Boolean
        get() = info.options["clientPin"] == true

    override val supportsCredentialManagement: Boolean
        get() = CredentialManagement.isSupported(info)

    override fun pinRetries(): Int = ctap { clientPin.pinRetries.count }

    override fun pinToken(pin: CharArray, permissions: Int, rpId: String?): PinToken =
        ctap { PinToken(clientPin.getPinToken(pin, permissions, rpId)) }

    override fun getAssertion(
        rpId: String,
        clientDataHash: ByteArray,
        credentialId: ByteArray,
        userPresence: Boolean,
        pinToken: PinToken?,
    ): Assertion = ctap {
        val command = CommandState().also { state = it }
        val assertion = session.getAssertions(
            rpId,
            clientDataHash,
            listOf(mapOf("type" to "public-key", "id" to credentialId)),
            null,
            mapOf("up" to userPresence),
            pinToken?.let { protocol.authenticate(it.bytes, clientDataHash) },
            pinToken?.let { protocol.version },
            command,
        ).first()
        Assertion(assertion.authenticatorData, assertion.signature)
    }

    override fun residentCredentials(pinToken: PinToken): List<ResidentCredential> = ctap {
        val management = CredentialManagement(session, protocol, pinToken.bytes)
        management.enumerateRps().flatMap { rp ->
            val rpId = rp.rp["id"] as? String ?: return@flatMap emptyList()
            management.enumerateCredentials(rp.rpIdHash).mapNotNull { credential ->
                val id = credential.credentialId["id"] as? ByteArray ?: return@mapNotNull null
                ResidentCredential(rpId, id, credential.publicKey, credential.user["name"] as? String)
            }
        }
    }

    override fun cancel() = state.cancel()

    override fun close() {
        try {
            session.close()
        } finally {
            onClose()
        }
    }

    private inline fun <T> ctap(block: () -> T): T =
        try {
            block()
        } catch (e: CtapException) {
            throw FidoException(e.ctapError.toInt() and 0xFF)
        } catch (e: CommandException) {
            throw SecurityKeyFailed("The security key failed: ${e.message}", e)
        }
}
