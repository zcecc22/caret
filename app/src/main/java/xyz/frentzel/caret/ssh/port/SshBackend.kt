package xyz.frentzel.caret.ssh.port

import xyz.frentzel.caret.ssh.sign.SshSigner
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The SSH library behind Caret, chosen once in `AppContainer`. Everything above this port speaks
 * only these types, so switching libraries is a new backend and that one line.
 */
interface SshBackend {
    /** A fresh, unconnected client. */
    fun newClient(): SshClient

    val keyFormats: KeyFormats
}

/**
 * One SSH transport: connect, authenticate, then open channels. Every call blocks; callers run them
 * on an IO dispatcher. [close] is idempotent and safe from any thread, which is how a caller
 * abandons a connect or login still in progress.
 *
 * Keepalive ([KEEPALIVE_INTERVAL_SECONDS]) and the key exchange timeout ([KEX_TIMEOUT_MS]) are the
 * backend's to set before connecting.
 */
interface SshClient : Closeable {
    /** TCP connect and key exchange; [check] decides on the host key. A refusal is [SshHostKeyRejected]. */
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

    /** The server's pre-login banner, empty if none. */
    val banner: String

    fun openTunnel(host: String, port: Int): SshTunnel

    /**
     * A PTY and a login shell. With [agent], agent forwarding is requested before the shell starts;
     * a server that refuses gets [AgentHandler.refused] and the shell starts without it.
     */
    fun openShell(pty: PtySpec, agent: AgentHandler?): SshShell

    /** A command on its own `exec` channel, without agent forwarding. */
    fun exec(command: String): SshExec
}

const val KEEPALIVE_INTERVAL_SECONDS = 15

// The library's usual 30 s bounds the KEX wait the host key dialog blocks inside. Comparing a
// fingerprint against the server and typing OVERRIDE on a phone keyboard takes longer than that.
// Only affects a server that completes TCP but never finishes KEX; socket connect is separate.
const val KEX_TIMEOUT_MS = 180_000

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

interface SshExec : SshStreams {
    val errorInput: InputStream

    /** Waits up to [timeoutMs] for the exit status after the streams end; null if none came. */
    fun exitStatus(timeoutMs: Long): Int?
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
