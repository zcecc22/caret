package xyz.frentzel.caret.ssh.sshj

import android.util.Log
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import net.schmizz.keepalive.KeepAliveRunner
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.DisconnectReason
import net.schmizz.sshj.common.IOUtils
import net.schmizz.sshj.connection.ConnectionException
import net.schmizz.sshj.connection.channel.Channel
import net.schmizz.sshj.connection.channel.direct.DirectConnection
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.method.AuthKeyboardInteractive
import net.schmizz.sshj.userauth.method.ChallengeResponseProvider
import net.schmizz.sshj.userauth.password.Resource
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

private const val LOG_TAG = "SshjBackend"
private const val KEEPALIVE_REQUEST = "keepalive@openssh.com"

// sshj's wording for "the server turned every method down", which is what a wrong password or key
// looks like. Kept to set SshAuthFailed.rejected; a reworded release only loses the friendlier text.
private const val SSHJ_EXHAUSTED_MESSAGE = "Exhausted available authentication methods"

// sshj's wording when the two algorithm lists share nothing (a plain TransportException, no reason
// code), followed by "[ours] and [theirs]". Kept to raise SshNegotiationFailed, which points the user at Allow Legacy Algorithms.
private const val SSHJ_NO_SETTLEMENT_MESSAGE = "Unable to reach a settlement"

/** [hierynomus/sshj](https://github.com/hierynomus/sshj) behind Caret's port. */
internal object SshjBackend : SshBackend {
    override fun newClient(timings: SshTimings, policy: CryptoPolicy): SshClient = SshjClient(timings, policy)

    override val keyFormats: KeyFormats = SshjKeyFormats
}

private class SshjClient(private val timings: SshTimings, private val policy: CryptoPolicy) : SshClient {
    private val ssh = SSHClient(sshjConfig(policy))

    @Volatile override var negotiated: Negotiated? = null
        private set

    init {
        // Called on every key exchange, the first and each rekey, before keys are derived.
        ssh.transport.addAlgorithmsVerifier {
            negotiated = Negotiated.of(it.keyExchangeAlgorithm, it.signatureAlgorithm, it.client2ServerCipherAlgorithm, it.client2ServerMACAlgorithm)
            true
        }
    }

    override fun connect(host: String, port: Int, check: HostKeyCheck) = hostKeyChecked(check) { ssh.connect(host, port) }

    override fun connectVia(tunnel: SshTunnel, check: HostKeyCheck) =
        hostKeyChecked(check) { ssh.connectVia((tunnel as SshjTunnel).connection) }

    private fun hostKeyChecked(check: HostKeyCheck, connect: () -> Unit) {
        ssh.addHostKeyVerifier(SshjHostKeyVerifier(check))
        // Before connect(): sshj starts the keepalive thread inside it, right after KEX, and only if
        // the interval is already set by then.
        ssh.connection.keepAlive.keepAliveInterval = timings.keepAliveIntervalSec
        (ssh.connection.keepAlive as KeepAliveRunner).maxAliveCount = timings.keepAliveMaxMissed
        ssh.transport.timeoutMs = timings.kexTimeoutMs
        ssh.connectTimeout = timings.connectTimeoutMs
        try {
            connect()
        } catch (e: Exception) {
            val refused = generateSequence<Throwable>(e) { it.cause }.take(10).any {
                it is TransportException && it.disconnectReason == DisconnectReason.HOST_KEY_NOT_VERIFIABLE
            }
            if (refused) throw SshHostKeyRejected(e.message ?: "Host key not accepted", e)
            val noSettlement = generateSequence<Throwable>(e) { it.cause }.take(10).mapNotNull { it.message }
                .firstOrNull { it.startsWith(SSHJ_NO_SETTLEMENT_MESSAGE) }
            if (noSettlement != null) {
                val offered = noSettlement.substringAfter("] and [", "").substringBefore(']').split(',').map { it.trim() }
                throw SshNegotiationFailed(noSettlement, e, CryptoPolicy.legacyHelps(policy, offered))
            }
            throw e
        }
    }

    override fun probe(timeoutMs: Long): Boolean {
        if (!ssh.isConnected) return false
        return try {
            ssh.connection.sendGlobalRequest(KEEPALIVE_REQUEST, true, ByteArray(0)).retrieve(timeoutMs, TimeUnit.MILLISECONDS)
            true
        } catch (e: ConnectionException) {
            // sshj delivers a failure reply as an error too; only a timeout or a dead transport
            // means the server didn't answer.
            val timedOut = generateSequence<Throwable>(e) { it.cause }.take(10).any { it is TimeoutException }
            !timedOut && ssh.isConnected
        } catch (_: Exception) {
            false
        }
    }

    override fun authPassword(username: String, password: String) = auth { ssh.authPassword(username, password) }

    override fun authPublicKey(username: String, signer: SshSigner) = auth { ssh.auth(username, signer.asAuthMethod()) }

    // An earlier build failed here with a NullPointerException inside sshj's `UserAuthImpl.handle`.
    // With sshj 0.50 it passes LiveServerAuthTest (one prompt, several rounds, OpenSSH PAM's empty
    // final round, a wrong answer); a run against OpenSSH with PAM on a device is still to do.
    override fun authKeyboardInteractive(username: String, prompter: Prompter) =
        auth { ssh.auth(username, AuthKeyboardInteractive(PrompterProvider(prompter))) }

    private fun auth(login: () -> Unit) {
        try {
            login()
        } catch (e: UserAuthException) {
            throw SshAuthFailed(e.message ?: "Authentication failed", e, rejected = e.message == SSHJ_EXHAUSTED_MESSAGE)
        }
    }

    override val isAuthenticated: Boolean get() = ssh.isAuthenticated

    // sshj has already cut "SSH-2.0-" off.
    override val serverVersion: String get() = ssh.transport.serverVersion.orEmpty()

    override val banner: String get() = ssh.userAuth.banner.orEmpty()

    override fun openTunnel(host: String, port: Int): SshTunnel = SshjTunnel(ssh.newDirectConnection(host, port))

    override fun openShell(pty: PtySpec, agent: AgentHandler?): SshShell {
        val session: Session =
            if (agent == null) ssh.startSession() else AgentForwardingSession(ssh.connection, ssh.remoteCharset).also { it.open() }
        var opener: AgentChannelOpener? = null
        try {
            session.allocatePTY(pty.term, pty.cols, pty.rows, 0, 0, emptyMap())
            if (session is AgentForwardingSession && agent != null) {
                // Attached before the request, so a channel the server opens straight after accepting
                // cannot arrive unhandled.
                opener = AgentChannelOpener(ssh.connection) { agent.open(ChannelStreams(it)) }.also(ssh.connection::attach)
                try {
                    session.requestAgentForwarding()
                } catch (e: ConnectionException) {
                    Log.i(LOG_TAG, "agent forwarding refused: ${e.message}")
                    ssh.connection.forget(opener)
                    opener = null
                    agent.refused()
                }
            }
            return SshjShell(session, session.startShell(), opener)
        } catch (t: Throwable) {
            opener?.let { runCatching { ssh.connection.forget(it) } }
            runCatching { session.close() }
            throw t
        }
    }

    override fun exec(command: String): SshStreams {
        val session = ssh.startSession()
        try {
            val running = session.exec(command)
            return object : SshStreams {
                override val input: InputStream get() = running.inputStream
                override val output: OutputStream get() = running.outputStream

                override fun close() = IOUtils.closeQuietly(running, session)
            }
        } catch (t: Throwable) {
            runCatching { session.close() }
            throw t
        }
    }

    override fun close() = ssh.disconnect()

    private inner class SshjShell(
        private val session: Session,
        private val shell: Session.Shell,
        private val opener: AgentChannelOpener?,
    ) : SshShell {
        override val input: InputStream get() = shell.inputStream
        override val output: OutputStream get() = shell.outputStream

        // sshj takes the total pixel size, which servers ignore in favour of cols and rows.
        override fun resize(cols: Int, rows: Int) = shell.changeWindowDimensions(cols, rows, 0, 0)

        override fun close() {
            opener?.let { runCatching { ssh.connection.forget(it) } }
            IOUtils.closeQuietly(shell, session)
        }
    }
}

private class SshjTunnel(val connection: DirectConnection) : SshTunnel {
    override val input: InputStream get() = connection.inputStream
    override val output: OutputStream get() = connection.outputStream

    override fun close() = connection.close()
}

private class ChannelStreams(private val channel: Channel) : SshStreams {
    override val input: InputStream get() = channel.inputStream
    override val output: OutputStream get() = channel.outputStream

    override fun close() = channel.close()
}

/** sshj calls [init] once per round, then [getResponse] per prompt. */
private class PrompterProvider(private val prompter: Prompter) : ChallengeResponseProvider {
    private var name = ""
    private var instruction = ""

    override fun getSubmethods(): List<String> = emptyList()

    override fun init(resource: Resource<*>, name: String, instruction: String) {
        this.name = name
        this.instruction = instruction
    }

    override fun getResponse(prompt: String, echo: Boolean): CharArray =
        prompter.respond(name, instruction, prompt, echo).toCharArray()

    override fun shouldRetry(): Boolean = false
}
