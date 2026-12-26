package xyz.frentzel.caret.ssh.port

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import xyz.frentzel.caret.ssh.sign.SshSigner

/**
 * The SSH library behind Caret, chosen once in `AppContainer`. Everything above this port speaks
 * only these types, so switching libraries is a new backend and that one line.
 */
interface SshBackend {
    /** A fresh, unconnected client, bounded by [timings], offering exactly [policy]'s algorithms. */
    fun newClient(timings: SshTimings = SshTimings.DEFAULT, policy: CryptoPolicy = CryptoPolicy.MODERN): SshClient

    val keyFormats: KeyFormats
}

/**
 * The time bounds every backend must honour, set before connecting.
 *
 * - [connectTimeoutMs]: the TCP connect. Without it an address that drops packets waits for the
 *   OS (about two minutes on Linux).
 * - [kexTimeoutMs]: the key exchange. The library's usual 30 s also bounds the host key dialog,
 *   which blocks inside KEX: comparing a fingerprint and typing OVERRIDE on a phone takes longer.
 * - [keepAliveIntervalSec], [keepAliveMaxMissed]: dead-peer detection. See [SshClient].
 */
data class SshTimings(
    val connectTimeoutMs: Int = 15_000,
    val kexTimeoutMs: Int = 180_000,
    val keepAliveIntervalSec: Int = 15,
    val keepAliveMaxMissed: Int = 3,
) {
    companion object {
        val DEFAULT = SshTimings()
    }
}

/** This backend with [fixed] in place of whatever timings a caller asks for: tests shorten them. */
fun SshBackend.withTimings(fixed: SshTimings): SshBackend {
    val inner = this
    return object : SshBackend {
        override fun newClient(timings: SshTimings, policy: CryptoPolicy): SshClient = inner.newClient(fixed, policy)
        override val keyFormats: KeyFormats get() = inner.keyFormats
    }
}

/**
 * One SSH transport: connect, authenticate, then open channels. Every call blocks; callers run them
 * on an IO dispatcher. [close] is idempotent and safe from any thread, which is how a caller
 * abandons a connect or login still in progress.
 *
 * The backend applies its [SshTimings] before connecting. Keepalives are `keepalive@openssh.com`
 * with want-reply, every [SshTimings.keepAliveIntervalSec]; any reply counts, a failure included.
 * After [SshTimings.keepAliveMaxMissed] unanswered ones the transport is closed, so an open shell's
 * stream ends with an IOException and the session reconnects. A keepalive that expects no reply
 * (an SSH_MSG_IGNORE heartbeat, both libraries' default) never notices a dead path
 * (LiveServerResilienceTest).
 */
interface SshClient : Closeable {
    /**
     * TCP connect and key exchange; [check] decides on the host key. A refusal is
     * [SshHostKeyRejected]; no algorithm in common with the server is [SshNegotiationFailed].
     */
    fun connect(host: String, port: Int, check: HostKeyCheck)

    /** [connect] over a `direct-tcpip` channel from another client of the same backend (ProxyJump). */
    fun connectVia(tunnel: SshTunnel, check: HostKeyCheck)

    /** The server rejecting the attempt is [SshAuthFailed] with `rejected` set. */
    fun authPassword(username: String, password: String)

    /** Offers [signer]'s key, its exact blob; the backend picks one of its `algorithms`. */
    fun authPublicKey(username: String, signer: SshSigner)

    fun authKeyboardInteractive(username: String, prompter: Prompter)

    /** Whether a login succeeded. */
    val isAuthenticated: Boolean

    /** What the last key exchange settled on; null before one completes. A rekey updates it. */
    val negotiated: Negotiated?

    /** The server's software as it names itself (`OpenSSH_9.9`, `dropbear_2024.86`); empty before a connection. */
    val serverVersion: String

    /** The server's pre-login banner, empty if none. */
    val banner: String

    fun openTunnel(host: String, port: Int): SshTunnel

    /**
     * A PTY and a login shell. With [agent], agent forwarding is requested before the shell starts;
     * a server that refuses gets [AgentHandler.refused] and the shell starts without it.
     */
    fun openShell(pty: PtySpec, agent: AgentHandler?): SshShell

    /**
     * [command] on a channel of its own: no PTY and never the agent. [SshStreams.input] is what it
     * prints, without its errors. A server that refuses is an exception.
     */
    fun exec(command: String): SshStreams

    /**
     * Whether the server still answers: one `keepalive@openssh.com` with want-reply, waiting up to
     * [timeoutMs]. Any reply counts, a failure included (OpenSSH answers that way). False if the
     * transport is closed or nothing came back in time; it never throws. Asked when the phone's
     * network changes, so a dead path is found at once instead of after the missed keepalives.
     */
    fun probe(timeoutMs: Long): Boolean
}

data class PtySpec(val term: String, val cols: Int, val rows: Int)

/** A channel's two directions. [close] ends the channel. */
interface SshStreams : Closeable {
    val input: InputStream
    val output: OutputStream
}

/** A `direct-tcpip` channel, used to reach the next hop. */
interface SshTunnel : SshStreams

interface SshShell : SshStreams {
    fun resize(cols: Int, rows: Int)
}

/** Serves agent forwarding for one shell. Both calls come from the backend's own threads. */
interface AgentHandler {
    /**
     * A channel the server opened. Must return promptly (serve on another thread) and throws to
     * turn the channel away, which is also how channels arriving after the session ends are refused.
     */
    fun open(channel: SshStreams)

    /** The server refused the request; the shell runs without forwarding. */
    fun refused()
}

/** Keyboard-interactive: one answer per prompt; an empty answer fails the round. */
fun interface Prompter {
    fun respond(name: String, instruction: String, prompt: String, echo: Boolean): String
}

/** The server turned the login down. [rejected]: it rejected the credentials, as opposed to an error on the way. */
class SshAuthFailed(message: String, cause: Throwable?, val rejected: Boolean) : IOException(message, cause)

/** The host key check refused the server's key. */
class SshHostKeyRejected(message: String, cause: Throwable?) : IOException(message, cause)
