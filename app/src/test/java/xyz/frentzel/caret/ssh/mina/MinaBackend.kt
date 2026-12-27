package xyz.frentzel.caret.ssh.mina

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.KeyPair
import java.security.PublicKey
import java.time.Duration
import java.util.AbstractMap.SimpleImmutableEntry
import java.util.EnumSet
import kotlin.concurrent.thread
import org.apache.sshd.agent.SshAgent
import org.apache.sshd.agent.SshAgentFactory
import org.apache.sshd.agent.SshAgentKeyConstraint
import org.apache.sshd.agent.SshAgentServer
import org.apache.sshd.client.ClientBuilder
import org.apache.sshd.client.auth.UserAuthFactory
import org.apache.sshd.client.auth.keyboard.UserAuthKeyboardInteractiveFactory
import org.apache.sshd.client.auth.keyboard.UserInteraction
import org.apache.sshd.client.auth.password.UserAuthPasswordFactory
import org.apache.sshd.client.auth.pubkey.UserAuthPublicKeyFactory
import org.apache.sshd.client.channel.ChannelDirectTcpip
import org.apache.sshd.client.channel.ChannelShell
import org.apache.sshd.client.config.hosts.HostConfigEntryResolver
import org.apache.sshd.client.future.DefaultOpenFuture
import org.apache.sshd.client.future.OpenFuture
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.common.FactoryManager
import org.apache.sshd.common.SshConstants
import org.apache.sshd.common.channel.AbstractChannel
import org.apache.sshd.common.channel.Channel
import org.apache.sshd.common.channel.ChannelFactory
import org.apache.sshd.common.channel.ChannelOutputStream
import org.apache.sshd.common.cipher.BuiltinCiphers
import org.apache.sshd.common.kex.BuiltinDHFactories
import org.apache.sshd.common.kex.KexProposalOption
import org.apache.sshd.common.keyprovider.KeyIdentityProvider
import org.apache.sshd.common.mac.BuiltinMacs
import org.apache.sshd.common.session.ConnectionService
import org.apache.sshd.common.session.Session
import org.apache.sshd.common.session.SessionContext
import org.apache.sshd.common.session.helpers.SessionHelper
import org.apache.sshd.common.util.buffer.Buffer
import org.apache.sshd.common.util.buffer.ByteArrayBuffer
import org.apache.sshd.common.util.net.SshdSocketAddress
import org.apache.sshd.core.CoreModuleProperties
import org.apache.sshd.server.channel.AbstractServerChannel
import xyz.frentzel.caret.ssh.port.AgentHandler
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.port.KeyFormats
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.ssh.port.Prompter
import xyz.frentzel.caret.ssh.port.PtySpec
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.port.SshClient
import xyz.frentzel.caret.ssh.port.SshHostKeyRejected
import xyz.frentzel.caret.ssh.port.SshNegotiationFailed
import xyz.frentzel.caret.ssh.port.SshShell
import xyz.frentzel.caret.ssh.port.SshStreams
import xyz.frentzel.caret.ssh.port.SshTimings
import xyz.frentzel.caret.ssh.port.SshTunnel
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader

private const val AGENT_CHANNEL_TYPE = "auth-agent@openssh.com"
private const val TIMEOUT_MS = 30_000L

// MINA's wording when the server turned every offered method down.
private const val MINA_NO_MORE_METHODS = "No more authentication methods available"

/**
 * Apache MINA SSHD's client behind Caret's port, test sources only: the live tests run against it
 * as well as sshj, so a port that only fits sshj fails here first. Signing goes through MINA's own
 * route for keys it doesn't hold, an [SshAgent], so Caret's signers (gated, Keystore, FIDO,
 * certificates) sign for it.
 */
internal object MinaBackend : SshBackend {
    override fun newClient(timings: SshTimings, policy: CryptoPolicy): SshClient = MinaClient(timings, policy)

    override val keyFormats: KeyFormats = MinaKeyFormats
}

internal fun PublicKey.sshBlob(): ByteArray = ByteArrayBuffer().also { it.putRawPublicKey(this) }.compactData

internal fun SshPublicKey.toMina(): PublicKey = ByteArrayBuffer(blob).rawPublicKey

private class MinaClient(private val timings: SshTimings, private val policy: CryptoPolicy) : SshClient {
    @Volatile private var signer: SshSigner? = null
    @Volatile private var prompter: Prompter? = null
    @Volatile private var agentHandler: AgentHandler? = null
    @Volatile private var check: HostKeyCheck? = null
    @Volatile private var checkedHost = ""
    @Volatile private var checkedPort = 0
    @Volatile private var hostKeyRefused = false
    @Volatile private var bannerText = ""
    @Volatile private var session: ClientSession? = null
    private var relay: ServerSocket? = null

    private val client = org.apache.sshd.client.SshClient.setUpDefaultClient().apply {
        // Nothing from ~/.ssh: no identities, no config, no known_hosts.
        keyIdentityProvider = KeyIdentityProvider.EMPTY_KEYS_PROVIDER
        hostConfigEntryResolver = HostConfigEntryResolver.EMPTY
        serverKeyVerifier = org.apache.sshd.client.keyverifier.ServerKeyVerifier { _, _, key -> verifyHostKey(key) }
        // Caret checks certificates itself: see SshjConfig.
        CoreModuleProperties.ABORT_ON_INVALID_CERTIFICATE.set(this, false)
        CoreModuleProperties.HEARTBEAT_INTERVAL.set(this, Duration.ofSeconds(timings.keepAliveIntervalSec.toLong()))
        // A keepalive that expects a reply, as SshClient requires: MINA's default heartbeat is an
        // SSH_MSG_IGNORE that never notices a dead path. The reply wait is one interval, and the
        // session closes after keepAliveMaxMissed unanswered requests.
        CoreModuleProperties.HEARTBEAT_REQUEST.set(this, "keepalive@openssh.com")
        CoreModuleProperties.HEARTBEAT_REPLY_WAIT.set(this, Duration.ofSeconds(timings.keepAliveIntervalSec.toLong()))
        CoreModuleProperties.HEARTBEAT_NO_REPLY_MAX.set(this, timings.keepAliveMaxMissed)
        // Exactly the policy's lists, as every backend must offer; MINA adds ext-info-c and the
        // strict key exchange marker itself.
        keyExchangeFactories = policy.keyExchange.mapNotNull { name ->
            BuiltinDHFactories.fromFactoryName(name)?.takeIf { it.isSupported }?.let(ClientBuilder.DH2KEX::apply)
        }
        cipherFactories = policy.ciphers.mapNotNull { name -> BuiltinCiphers.fromFactoryName(name)?.takeIf { it.isSupported } }
        macFactories = policy.macs.mapNotNull { name -> BuiltinMacs.fromFactoryName(name)?.takeIf { it.isSupported } }
        agentFactory = SignerAgentFactory()
        userInteraction = Interaction()
        start()
    }

    private fun verifyHostKey(key: PublicKey): Boolean {
        val accepted = runCatching { check!!.verify(checkedHost, checkedPort, SshPublicKey.fromBlob(key.sshBlob())) }.getOrDefault(false)
        if (!accepted) hostKeyRefused = true
        return accepted
    }

    override fun connect(host: String, port: Int, check: HostKeyCheck) = open(host, port, host, port, check)

    override fun connectVia(tunnel: SshTunnel, check: HostKeyCheck) {
        tunnel as MinaTunnel
        // MINA connects only to sockets, so the tunnel gets one: a loopback relay for this client.
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { relay = it }
        thread(isDaemon = true, name = "mina-relay") {
            runCatching {
                val socket = server.accept()
                pump(socket.getInputStream(), tunnel.output)
                pump(tunnel.input, socket.getOutputStream())
            }
        }
        open("127.0.0.1", server.localPort, tunnel.host, tunnel.port, check)
    }

    private fun open(dialHost: String, dialPort: Int, host: String, port: Int, check: HostKeyCheck) {
        this.check = check
        checkedHost = host
        checkedPort = port
        // MINA wants the username now; it is replaced before each login.
        // MINA's own timeout says only "Failed to get operation result": give the port the
        // SocketTimeoutException a plain socket throws, as sshj does.
        val s = try {
            client.connect("caret", dialHost, dialPort).verify(timings.connectTimeoutMs.toLong()).session
        } catch (e: java.nio.channels.UnresolvedAddressException) {
            // NIO's word for a name that doesn't resolve; the port speaks a plain socket's.
            throw java.net.UnknownHostException(dialHost).apply { initCause(e) }
        } catch (e: org.apache.sshd.common.SshException) {
            if (generateSequence<Throwable>(e) { it.cause }.any { it is java.nio.channels.UnresolvedAddressException }) {
                throw java.net.UnknownHostException(dialHost).apply { initCause(e) }
            }
            // Nobody listening, which MINA wraps and a plain socket doesn't.
            generateSequence<Throwable>(e) { it.cause }.firstOrNull { it is java.net.ConnectException }?.let { throw it }
            if (e.cause == null || e.cause is java.util.concurrent.TimeoutException || e.message?.contains("Failed to get operation result") == true) {
                throw java.net.SocketTimeoutException("connect to $dialHost:$dialPort timed out").apply { initCause(e) }
            }
            throw e
        }
        session = s
        val events = s.waitFor(EnumSet.of(ClientSession.ClientSessionEvent.WAIT_AUTH, ClientSession.ClientSessionEvent.CLOSED), timings.kexTimeoutMs.toLong())
        if (hostKeyRefused) throw SshHostKeyRejected("Host key not accepted for $host:$port", null)
        if (ClientSession.ClientSessionEvent.WAIT_AUTH !in events) {
            unmatched(s)?.let { throw SshNegotiationFailed("No algorithm in common with $host:$port", null, CryptoPolicy.legacyHelps(policy, it)) }
        }
        if (ClientSession.ClientSessionEvent.WAIT_AUTH !in events) throw IOException("Key exchange with $host:$port failed: $events")
    }

    override fun probe(timeoutMs: Long): Boolean {
        val s = session?.takeIf { it.isOpen } ?: return false
        // request() returns null for a failure reply, which is still an answer; it throws when
        // nothing came back in time or the session closed.
        // The buffer is the whole message: MINA writes neither the name nor want-reply itself.
        val request = s.createBuffer(org.apache.sshd.common.SshConstants.SSH_MSG_GLOBAL_REQUEST).apply {
            putString("keepalive@openssh.com")
            putBoolean(true)
        }
        return runCatching { s.request("keepalive@openssh.com", request, timeoutMs); true }.getOrDefault(false)
    }

    override fun authPassword(username: String, password: String) =
        login(username, UserAuthPasswordFactory.INSTANCE) { it.addPasswordIdentity(password) }

    override fun authPublicKey(username: String, signer: SshSigner) {
        this.signer = signer
        login(username, UserAuthPublicKeyFactory.INSTANCE) {}
    }

    override fun authKeyboardInteractive(username: String, prompter: Prompter) {
        this.prompter = prompter
        login(username, UserAuthKeyboardInteractiveFactory.INSTANCE) {}
    }

    private fun login(username: String, method: UserAuthFactory, setUp: (ClientSession) -> Unit) {
        val s = checkNotNull(session) { "not connected" }
        (s as SessionHelper).username = username
        s.userAuthFactories = listOf(method)
        setUp(s)
        try {
            s.auth().verify(TIMEOUT_MS)
        } catch (e: Exception) {
            throw SshAuthFailed(e.message ?: "Authentication failed", e, rejected = e.message?.contains(MINA_NO_MORE_METHODS) == true)
        }
    }

    override val isAuthenticated: Boolean get() = session?.isAuthenticated == true

    override val negotiated: Negotiated?
        get() {
            val s = session ?: return null
            val kex = s.getNegotiatedKexParameter(KexProposalOption.ALGORITHMS) ?: return null
            return Negotiated.of(
                kex,
                s.getNegotiatedKexParameter(KexProposalOption.SERVERKEYS).orEmpty(),
                s.getNegotiatedKexParameter(KexProposalOption.C2SENC).orEmpty(),
                s.getNegotiatedKexParameter(KexProposalOption.C2SMAC),
            )
        }

    // MINA closes the session on a failed negotiation and keeps the reason only in its log; the
    // proposals it exchanged show it: some category with nothing in common. Returns what the server listed there.
    private fun unmatched(s: ClientSession): Set<String>? =
        KexProposalOption.VALUES.filter { it != KexProposalOption.C2SLANG && it != KexProposalOption.S2CLANG }.firstNotNullOfOrNull { option ->
            val ours = s.clientKexProposals[option]?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
            val theirs = s.serverKexProposals[option]?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()
            theirs.takeIf { ours.isNotEmpty() && theirs.isNotEmpty() && (ours intersect theirs).isEmpty() }
        }

    override val serverVersion: String get() = session?.serverVersion.orEmpty().removePrefix("SSH-2.0-")

    override val banner: String get() = bannerText

    override fun openTunnel(host: String, port: Int): SshTunnel {
        val channel = checkNotNull(session).createDirectTcpipChannel(SshdSocketAddress.LOCALHOST_ADDRESS, SshdSocketAddress(host, port))
        channel.open().verify(TIMEOUT_MS)
        return MinaTunnel(host, port, channel)
    }

    // MINA sends auth-agent-req without want-reply, so it never learns of a refusal:
    // AgentHandler.refused() is never called (the refusal test skips this backend).
    override fun openShell(pty: PtySpec, agent: AgentHandler?): SshShell {
        agentHandler = agent
        val channel = checkNotNull(session).createShellChannel()
        channel.ptyType = pty.term
        channel.ptyColumns = pty.cols
        channel.ptyLines = pty.rows
        channel.isAgentForwarding = agent != null
        channel.open().verify(TIMEOUT_MS)
        return MinaShell(channel)
    }

    override fun exec(command: String): SshStreams {
        val channel = checkNotNull(session).createExecChannel(command)
        channel.open().verify(TIMEOUT_MS)
        return object : SshStreams {
            override val input: InputStream = EofChecked(channel.invertedOut, channel)
            override val output: OutputStream get() = channel.invertedIn

            override fun close() {
                channel.close(false)
            }
        }
    }

    override fun close() {
        runCatching { relay?.close() }
        runCatching { session?.close(true) }
        runCatching { client.stop() }
    }

    private inner class Interaction : UserInteraction {
        override fun welcome(session: ClientSession, banner: String, lang: String?) {
            bannerText = banner
        }

        override fun interactive(
            session: ClientSession,
            name: String?,
            instruction: String?,
            lang: String?,
            prompt: Array<String>,
            echo: BooleanArray,
        ): Array<String> {
            val answering = checkNotNull(prompter) { "no keyboard-interactive login in progress" }
            return Array(prompt.size) { answering.respond(name.orEmpty(), instruction.orEmpty(), prompt[it], echo[it]) }
        }

        override fun getUpdatedPassword(session: ClientSession, prompt: String?, lang: String?): String? = null
    }

    private inner class SignerAgentFactory : SshAgentFactory {
        override fun getChannelForwardingFactories(manager: FactoryManager): List<ChannelFactory> = listOf(
            object : ChannelFactory {
                override fun getName(): String = AGENT_CHANNEL_TYPE

                override fun createChannel(session: Session): Channel = AgentChannel { agentHandler }
            },
        )

        override fun createClient(session: Session, manager: FactoryManager): SshAgent = SignerAgent { signer }

        override fun createServer(service: ConnectionService): SshAgentServer = throw UnsupportedOperationException()
    }
}

private fun pump(from: InputStream, to: OutputStream) = thread(isDaemon = true, name = "mina-relay-pump") {
    runCatching {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val read = from.read(buffer)
            if (read < 0) break
            to.write(buffer, 0, read)
            to.flush()
        }
    }
    runCatching { to.close() }
}

/** MINA's view of Caret's signer: one identity, and its signature without the algorithm name. */
private class SignerAgent(private val signer: () -> SshSigner?) : SshAgent {
    override fun getIdentities(): Iterable<Map.Entry<PublicKey, String>> =
        listOfNotNull(signer()?.let { SimpleImmutableEntry(it.publicKey.toMina(), "caret") })

    override fun sign(session: SessionContext?, key: PublicKey, algo: String?, data: ByteArray): Map.Entry<String, ByteArray> {
        val current = checkNotNull(signer()) { "no signer" }
        val algorithm = algo?.takeIf { it in current.algorithms } ?: current.algorithms.first()
        val reader = SshWireReader(current.sign(algorithm, data))
        reader.utf8()
        // MINA writes an sk signature's tail (flags, counter) itself only from what it is given raw.
        val signature = if (current.publicKey.isSecurityKey) reader.rest() else reader.string()
        return SimpleImmutableEntry(algorithm, signature)
    }

    override fun addIdentity(key: KeyPair, comment: String, vararg constraints: SshAgentKeyConstraint) = throw UnsupportedOperationException()

    override fun removeIdentity(key: PublicKey) = throw UnsupportedOperationException()

    override fun removeAllIdentities() = throw UnsupportedOperationException()

    override fun isOpen(): Boolean = true

    override fun close() {}
}

/** An agent channel the server opened, handed to Caret's [AgentHandler] as two streams. */
private class AgentChannel(private val handler: () -> AgentHandler?) : AbstractServerChannel("", emptyList(), null) {
    private val toHandler = PipedOutputStream()
    private val handlerInput = PipedInputStream(toHandler, 64 * 1024)

    override fun doInit(buffer: Buffer): OpenFuture {
        val future = DefaultOpenFuture(this, this)
        try {
            val output = ChannelOutputStream(this, remoteWindow, log, SshConstants.SSH_MSG_CHANNEL_DATA, true)
            val serving = handler() ?: throw IOException("agent forwarding is off")
            serving.open(object : SshStreams {
                override val input: InputStream = handlerInput
                override val output: OutputStream = output

                override fun close() {
                    this@AgentChannel.close(false)
                }
            })
            signalChannelOpenSuccess()
            future.setOpened()
        } catch (t: Throwable) {
            signalChannelOpenFailure(t)
            future.setException(t)
        }
        return future
    }

    override fun doWriteData(data: ByteArray, off: Int, len: Long) {
        toHandler.write(data, off, len.toInt())
        toHandler.flush()
        localWindow.release(len)
    }

    override fun doWriteExtendedData(data: ByteArray, off: Int, len: Long) = throw UnsupportedOperationException()

    override fun handleEof() {
        runCatching { toHandler.close() }
        super.handleEof()
    }
}

/**
 * A channel's stream that fails like a dropped connection when it ends without the server's EOF.
 * MINA ends it quietly either way; Caret tells a clean exit from a lost connection by that.
 */
private class EofChecked(private val stream: InputStream, private val channel: AbstractChannel) : InputStream() {
    override fun read(): Int = stream.read().also { if (it < 0) checkEof() }

    override fun read(b: ByteArray, off: Int, len: Int): Int = stream.read(b, off, len).also { if (it < 0) checkEof() }

    override fun available(): Int = stream.available()

    override fun close() = stream.close()

    private fun checkEof() {
        if (!channel.isEofSignalled) throw IOException("Connection lost")
    }
}

private class MinaTunnel(val host: String, val port: Int, private val channel: ChannelDirectTcpip) : SshTunnel {
    override val input: InputStream = EofChecked(channel.invertedOut, channel)
    override val output: OutputStream get() = channel.invertedIn

    override fun close() {
        channel.close(false)
    }
}

private class MinaShell(private val channel: ChannelShell) : SshShell {
    override val input: InputStream = EofChecked(channel.invertedOut, channel)
    override val output: OutputStream get() = channel.invertedIn

    override fun resize(cols: Int, rows: Int) = channel.sendWindowChange(cols, rows)

    override fun close() {
        channel.close(false)
    }
}

