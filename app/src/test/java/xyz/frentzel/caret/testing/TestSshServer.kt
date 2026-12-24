package xyz.frentzel.caret.testing

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.apache.sshd.agent.SshAgent
import org.apache.sshd.agent.local.ProxyAgentFactory
import org.apache.sshd.common.PropertyResolverUtils
import org.apache.sshd.common.SshConstants
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.util.buffer.Buffer
import org.apache.sshd.core.CoreModuleProperties
import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.Signal
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.AbstractUserAuth
import org.apache.sshd.server.auth.AbstractUserAuthFactory
import org.apache.sshd.server.auth.UserAuth
import org.apache.sshd.server.auth.password.UserAuthPasswordFactory
import org.apache.sshd.server.auth.pubkey.UserAuthPublicKeyFactory
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.forward.AcceptAllForwardingFilter
import org.apache.sshd.server.forward.AgentForwardingFilter
import org.apache.sshd.server.forward.ForwardingFilter
import org.apache.sshd.server.forward.X11ForwardingFilter
import org.apache.sshd.server.session.ServerSession
import org.junit.rules.ExternalResource

/** One prompt of a keyboard-interactive round, and the answer the server accepts for it. */
data class KiPrompt(val text: String, val echo: Boolean, val expected: String)

/**
 * One `SSH_MSG_USERAUTH_INFO_REQUEST`. An empty [prompts] list is legal and is what OpenSSH's PAM
 * path sends as a last round before success: the client must answer it with zero responses.
 */
data class KiRound(val prompts: List<KiPrompt>, val name: String = "", val instruction: String = "")

/** Every key the tests use for the server: EC P-256, which both sshj and MINA support without extras. */
fun newEcKeyPair(): KeyPair =
    KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

/**
 * An in-JVM SSH server (Apache MINA SSHD) on 127.0.0.1 and a random port, for testing the client
 * against a real transport without root, Docker or the network.
 *
 * Logins are whatever the test configures: [passwords], [authorizedKeys] and a scripted
 * [keyboardInteractive] exchange, all checked by the server itself. A shell request gets a
 * [TestShell] that echoes input and records PTY sizes; an `exec` request runs the command through
 * the real `/bin/sh` with `HOME` set to [home], so remote commands such as key enrolment do real file
 * work in a temporary directory. `direct-tcpip` is accepted, so two instances chain as jump host and
 * target, and agent forwarding is accepted unless [allowAgent] is false.
 */
class TestSshServer(
    /** Only these key exchanges, ciphers and MACs, by SSH name; null keeps MINA's defaults. */
    private val keyExchange: List<String>? = null,
    private val ciphers: List<String>? = null,
    private val macs: List<String>? = null,
) : ExternalResource() {
    val passwords = java.util.concurrent.ConcurrentHashMap<String, String>()
    val authorizedKeys = CopyOnWriteArrayList<PublicKey>()

    /** CA keys whose user certificates sign in, as `TrustedUserCAKeys` would list them. */
    val trustedUserCas = CopyOnWriteArrayList<PublicKey>()

    /** Every key a client offered, as the server parsed it. */
    val offeredKeys = CopyOnWriteArrayList<PublicKey>()

    @Volatile
    var keyboardInteractive: List<KiRound>? = null

    @Volatile
    var allowAgent = true

    /** False: every shell request is refused, as a server with a broken login shell does. */
    @Volatile
    var allowShell = true

    /** While set, every password check blocks on it: lets a test act while a login is in flight. */
    @Volatile
    var passwordGate: CountDownLatch? = null

    val passwordChecks = AtomicInteger()
    val shells = CopyOnWriteArrayList<TestShell>()
    val execs = CopyOnWriteArrayList<String>()

    lateinit var home: File
        private set

    @Volatile
    var hostKey: KeyPair = newEcKeyPair()
        private set

    private lateinit var server: SshServer

    val port: Int get() = server.port

    /** Sessions still open on the server side, authenticated or not. */
    val openSessions: Int get() = server.activeSessions.count { it.isOpen }

    override fun before() = start()

    override fun after() = stop()

    fun start() {
        home = Files.createTempDirectory("caret-sshd").toFile()
        server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = KeyPairProvider { listOf(hostKey) }
            keyExchange?.let { names ->
                keyExchangeFactories = names.map {
                    org.apache.sshd.server.ServerBuilder.DH2KEX.apply(checkNotNull(org.apache.sshd.common.kex.BuiltinDHFactories.fromFactoryName(it)) { it })
                }
            }
            ciphers?.let { names -> cipherFactories = names.map { checkNotNull(org.apache.sshd.common.cipher.BuiltinCiphers.fromFactoryName(it)) { it } } }
            macs?.let { names -> macFactories = names.map { checkNotNull(org.apache.sshd.common.mac.BuiltinMacs.fromFactoryName(it)) { it } } }
            userAuthFactories = listOf(
                UserAuthPublicKeyFactory.INSTANCE,
                ScriptedKeyboardInteractiveFactory(),
                UserAuthPasswordFactory.INSTANCE,
            )
            setPasswordAuthenticator { user, password, _ ->
                passwordChecks.incrementAndGet()
                passwordGate?.await(30, TimeUnit.SECONDS)
                passwords[user] == password
            }
            // By value: sshj and MINA load keys through different JCA providers, whose encodings differ.
            setPublickeyAuthenticator { _, key, _ ->
                offeredKeys += key
                if (key is org.apache.sshd.common.config.keys.OpenSshCertificate) {
                    trustedUserCas.any { KeyUtils.compareKeys(it, key.caPubKey) }
                } else {
                    authorizedKeys.any { KeyUtils.compareKeys(it, key) }
                }
            }
            agentFactory = ProxyAgentFactory()
            forwardingFilter = ForwardingFilter.asForwardingFilter(
                AgentForwardingFilter { _, _ -> allowAgent },
                X11ForwardingFilter.of(false),
                AcceptAllForwardingFilter.INSTANCE,
            )
            shellFactory = org.apache.sshd.server.shell.ShellFactory {
                if (!allowShell) throw java.io.IOException("shell refused")
                TestShell().also { shells += it }
            }
            setCommandFactory { _, command -> execs += command; ShellCommand(command, home) }
        }
        server.start()
    }

    fun stop() {
        runCatching { server.stop(true) }
        runCatching { home.deleteRecursively() }
    }

    /** Accepts the key in an OpenSSH public key line, as a line of `authorized_keys` would. */
    fun authorize(publicKeyLine: String) {
        authorizedKeys += if (xyz.frentzel.caret.ssh.isSecurityKey(publicKeyLine)) {
            // MINA's own parse: it compares sk keys only as its SkED25519PublicKey / SkEcdsaPublicKey.
            org.apache.sshd.common.config.keys.AuthorizedKeyEntry.parseAuthorizedKeyEntry(publicKeyLine)
                .resolvePublicKey(null, org.apache.sshd.common.config.keys.PublicKeyEntryResolver.FAILING)
        } else {
            checkNotNull(xyz.frentzel.caret.ssh.parsePublicKeyLine(publicKeyLine)) { "unparseable key line" }
        }
    }

    fun setBanner(text: String) {
        CoreModuleProperties.WELCOME_BANNER.set(server, text)
    }

    /** New sessions are offered a fresh host key, as after a server reinstall. */
    fun rotateHostKey(to: KeyPair = newEcKeyPair()) {
        hostKey = to
    }

    /** Closes every session abruptly, as a network drop would look from the client. */
    fun dropAllSessions() {
        server.activeSessions.toList().forEach { it.close(true) }
    }

    /**
     * Shell #[index] once its `start` has run. The factory lists a shell when MINA creates it, before
     * `start` records the environment and the first PTY size; returning then let tests read an empty
     * [TestShell.sizes] or a missing `TERM` now and then.
     */
    fun awaitShell(index: Int = 0, timeoutMs: Long = 5_000): TestShell {
        waitFor(timeoutMs, "shell #$index never created") { shells.size > index }
        return shells[index].also { it.awaitStarted(timeoutMs) }
    }

    /**
     * The agent the client forwarded on [shell]'s session, used the way a remote `ssh` or `git` would
     * use `SSH_AUTH_SOCK`.
     */
    fun agentFor(shell: TestShell): SshAgent {
        waitFor(message = "the client did not forward an agent") { shell.env["SSH_AUTH_SOCK"] != null }
        val socket = shell.env.getValue("SSH_AUTH_SOCK")
        PropertyResolverUtils.updateProperty(server, SshAgent.SSH_AUTHSOCKET_ENV_NAME, socket)
        return server.agentFactory.createClient(shell.session, server)
    }

    private inner class ScriptedKeyboardInteractiveFactory : AbstractUserAuthFactory(KEYBOARD_INTERACTIVE) {
        override fun createUserAuth(session: ServerSession): UserAuth = ScriptedKeyboardInteractive()
    }

    /**
     * MINA's own keyboard-interactive allows one challenge; OpenSSH's PAM path sends several, the
     * last often with no prompts at all. This sends each [KiRound] in turn and accepts only if every
     * answer matches.
     */
    private inner class ScriptedKeyboardInteractive : AbstractUserAuth(KEYBOARD_INTERACTIVE) {
        private var round = 0

        override fun doAuth(buffer: Buffer, init: Boolean): Boolean? {
            val rounds = keyboardInteractive ?: return false
            if (init) {
                round = 0
                return send(rounds[0])
            }
            val cmd = buffer.uByte
            check(cmd == SshConstants.SSH_MSG_USERAUTH_INFO_RESPONSE.toInt()) { "unexpected message $cmd" }
            val answers = List(buffer.int) { buffer.string }
            if (answers != rounds[round].prompts.map { it.expected }) return false
            round++
            return if (round < rounds.size) send(rounds[round]) else true
        }

        private fun send(round: KiRound): Boolean? {
            val out = serverSession.createBuffer(SshConstants.SSH_MSG_USERAUTH_INFO_REQUEST)
            out.putString(round.name)
            out.putString(round.instruction)
            out.putString("")
            out.putInt(round.prompts.size.toLong())
            round.prompts.forEach {
                out.putString(it.text)
                out.putBoolean(it.echo)
            }
            serverSession.writePacket(out)
            return null
        }
    }

    companion object {
        private const val KEYBOARD_INTERACTIVE = "keyboard-interactive"
    }
}

/**
 * The server side of an interactive shell: prints [PROMPT], echoes every byte back, records what
 * arrived and each window size, and exits with status 0 on a line reading `exit`.
 */
class TestShell : Command {
    private lateinit var input: InputStream
    private lateinit var output: OutputStream
    private var exit: ExitCallback? = null
    private val received = ByteArrayOutputStream()
    private val ended = CountDownLatch(1)

    lateinit var session: ServerSession
        private set

    @Volatile
    private var liveEnv: Environment? = null

    /**
     * The session's environment as it is now, not a copy from when the shell started: MINA can add
     * `SSH_AUTH_SOCK` after `start`, which made [TestSshServer.agentFor] fail now and then on CI.
     */
    val env: Map<String, String> get() = liveEnv?.env?.let { HashMap(it) } ?: emptyMap()

    /** The PTY size from `pty-req`, then one entry per `window-change`. */
    val sizes = CopyOnWriteArrayList<Pair<Int, Int>>()

    val isEnded: Boolean get() = ended.count == 0L

    private val started = CountDownLatch(1)

    fun awaitStarted(timeoutMs: Long = 5_000) =
        check(started.await(timeoutMs, TimeUnit.MILLISECONDS)) { "the shell was created but never started" }

    override fun setInputStream(`in`: InputStream) {
        input = `in`
    }

    override fun setOutputStream(out: OutputStream) {
        output = out
    }

    override fun setErrorStream(err: OutputStream) = Unit

    override fun setExitCallback(callback: ExitCallback) {
        exit = callback
    }

    override fun start(channel: ChannelSession, env: Environment) {
        session = channel.session
        liveEnv = env
        sizes += size(env)
        env.addSignalListener({ _, _ -> sizes += size(env) }, Signal.WINCH)
        started.countDown()
        thread(isDaemon = true, name = "test-shell") { pump() }
    }

    private fun size(env: Environment) =
        (env.env[Environment.ENV_COLUMNS]?.toIntOrNull() ?: 0) to (env.env[Environment.ENV_LINES]?.toIntOrNull() ?: 0)

    private fun pump() {
        try {
            send(PROMPT)
            val buffer = ByteArray(1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                synchronized(received) { received.write(buffer, 0, n) }
                output.write(buffer, 0, n)
                output.flush()
                if (receivedText().lines().any { it.trim() == "exit" }) {
                    exit?.onExit(0)
                    break
                }
            }
        } catch (_: Exception) {
            // The channel closed under the read, which is how most sessions end.
        } finally {
            ended.countDown()
        }
    }

    fun receivedText(): String = synchronized(received) { received.toString(Charsets.UTF_8) }

    fun send(text: String) {
        output.write(text.toByteArray(Charsets.UTF_8))
        output.flush()
    }

    /** Ends the shell the way a remote `exit` does: exit status, EOF, channel close. */
    fun exit(status: Int = 0) {
        exit?.onExit(status)
    }

    fun awaitEnded(timeoutMs: Long = 5_000) =
        check(ended.await(timeoutMs, TimeUnit.MILLISECONDS)) { "the shell did not end" }

    override fun destroy(channel: ChannelSession) {
        ended.countDown()
    }

    companion object {
        const val PROMPT = "caret-test$ "
    }
}

/** An `exec` request run by the real `/bin/sh`, with `HOME` pointing at the server's scratch home. */
private class ShellCommand(private val command: String, private val home: File) : Command {
    private lateinit var output: OutputStream
    private lateinit var error: OutputStream
    private var exit: ExitCallback? = null

    @Volatile
    private var process: Process? = null

    override fun setInputStream(`in`: InputStream) = Unit

    override fun setOutputStream(out: OutputStream) {
        output = out
    }

    override fun setErrorStream(err: OutputStream) {
        error = err
    }

    override fun setExitCallback(callback: ExitCallback) {
        exit = callback
    }

    override fun start(channel: ChannelSession, env: Environment) {
        val builder = ProcessBuilder("/bin/sh", "-c", command).directory(home)
        builder.environment()["HOME"] = home.absolutePath
        val started = builder.start()
        process = started
        started.outputStream.close()
        thread(isDaemon = true, name = "test-exec") {
            val out = thread(isDaemon = true) { copy(started.inputStream, output) }
            val err = thread(isDaemon = true) { copy(started.errorStream, error) }
            val status = started.waitFor()
            out.join()
            err.join()
            exit?.onExit(status)
        }
    }

    private fun copy(from: InputStream, to: OutputStream) {
        runCatching {
            from.copyTo(to)
            to.flush()
        }
    }

    override fun destroy(channel: ChannelSession) {
        process?.destroyForcibly()
    }
}

/** Accepts TCP connections and never says anything: a server that hangs before key exchange. */
class SilentServer : ExternalResource() {
    private lateinit var socket: ServerSocket
    private val accepted = CopyOnWriteArrayList<Socket>()

    val port: Int get() = socket.localPort

    override fun before() {
        socket = ServerSocket()
        socket.bind(InetSocketAddress("127.0.0.1", 0))
        thread(isDaemon = true, name = "silent-server") {
            while (!socket.isClosed) {
                runCatching { accepted += socket.accept() }
            }
        }
    }

    override fun after() {
        runCatching { socket.close() }
        accepted.forEach { runCatching { it.close() } }
    }
}

/** Polls [condition] until it holds or [timeoutMs] passes; there are no fixed sleeps in these tests. */
fun waitFor(timeoutMs: Long = 5_000, message: String, condition: () -> Boolean) {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000
    while (!condition()) {
        check(System.nanoTime() < deadline) { message }
        Thread.sleep(2)
    }
}
