package xyz.frentzel.caret.ssh

import java.io.File
import java.net.ProtocolFamily
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import xyz.frentzel.caret.ssh.port.SshStreams
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.testing.OpenSshServer
import xyz.frentzel.caret.testing.newEcKeyPair
import xyz.frentzel.caret.testing.waitFor

/** The real `ssh`, `ssh-keygen` and `git`, using Caret's forwarded agent as they would on a server. */
class OpenSshAgentTest {
    @get:Rule
    val server = OpenSshServer()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gate = SignatureGate()
    private val asked = CopyOnWriteArrayList<SignPrompt>()
    private val pair = newEcKeyPair()
    private val publicKey = SshPublicKey.of(pair.public)
    private lateinit var socket: File
    private lateinit var listener: ServerSocketChannel
    private var hostName: String? = "github.com"
    private val history by lazy { SignatureHistory(File(server.dir, "history")) }
    private var allow = true
    private val agent by lazy { SessionAgent(this, scope, history) {} }

    @Before
    fun startAgent() {
        scope.launch { gate.serve { prompt -> if (prompt.title != "probe") asked += prompt; allow || prompt.title == "probe" } }
        waitFor(message = "no screen") { gate.confirm(Any(), SignPrompt("probe", "")) == null }
        val approval = SignApproval(gate, "laptop")
        val handler = agent.handlerFor(listOf(AgentKey(pair.private, pair.public, "laptop", approval)), "nas", ::exec) { hostName }
        socket = File(server.dir, "agent.sock")
        listener = openUnixSocket().bind(UnixDomainSocketAddress.of(socket.path))
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val channel = listener.accept()
                    handler.open(object : SshStreams {
                        override val input = Channels.newInputStream(channel)
                        override val output = Channels.newOutputStream(channel)
                        override fun close() = channel.close()
                    })
                }
            }
        }
        File(server.dir, "id.pub").writeText(publicKey.line() + "\n")
        server.authorize(publicKey.line())
    }

    @After
    fun stop() {
        if (::listener.isInitialized) listener.close()
        agent.end()
        scope.cancel()
    }

    /** As the server would: `ps` sees the test's own `ssh` and `git`. */
    private fun exec(command: String): SshStreams {
        val process = ProcessBuilder("sh", "-c", command).start()
        return object : SshStreams {
            override val input get() = process.inputStream
            override val output get() = process.outputStream
            override fun close() {
                process.destroy()
            }
        }
    }

    private fun SignPrompt.line(name: String) = description!!.lines().single { it.startsWith("$name: ") }.substringAfter(": ")

    /** What the Host reported: the last paragraph, under its heading. */
    private val SignPrompt.reported get() = description!!.substringAfterLast("\n\n").lines().also {
        assertEquals("Command, as reported by nas:", it.first())
    }.drop(1).single()

    /** The JVM has this overload; the Android classes the tests compile against don't. */
    private fun openUnixSocket() = ServerSocketChannel::class.java.getMethod("open", ProtocolFamily::class.java)
        .invoke(null, StandardProtocolFamily.UNIX) as ServerSocketChannel

    private fun run(vararg command: String): String {
        val process = ProcessBuilder(*command).directory(server.dir).redirectErrorStream(true)
            .redirectInput(File("/dev/null")).apply {
                environment()["SSH_AUTH_SOCK"] = socket.path
                environment()["GIT_CONFIG_GLOBAL"] = "/dev/null"
                environment()["GIT_CONFIG_SYSTEM"] = "/dev/null"
                environment()["HOME"] = server.dir.path
            }.start()
        val out = process.inputStream.bufferedReader().readText()
        check(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0) { "${command.toList()}: $out" }
        return out
    }

    private fun ssh(vararg options: String) = run(
        "ssh", "-F", "none", "-p", "${server.port}", "-o", "StrictHostKeyChecking=no", "-o", "BatchMode=yes",
        "-o", "UserKnownHostsFile=${server.dir}/known", "-o", "LogLevel=ERROR", *options, "${server.user}@127.0.0.1",
    )

    @Test
    fun `ssh proves where each login goes`() {
        repeat(2) { assertEquals(true, OpenSshServer.READY in ssh()) }
        assertEquals(2, asked.size)
        assertEquals("Sign In to github.com?" to "Requested by nas", asked[0].title to asked[0].subtitle)
        // What started ssh: this very JVM.
        assertTrue(asked[0].reported, "java" in asked[0].reported)
        assertEquals(server.user, asked[0].line("Username"))
        assertEquals("laptop", asked[0].line("Key"))
        val record = history.load().single()
        assertEquals("Authentication to github.com as ${server.user}", record.purpose)
        assertEquals(listOf("nas", true, 2), listOf(record.requestedBy, record.signed, record.count))
    }

    @Test
    fun `a Host Caret doesn't know is shown by its fingerprint`() {
        hostName = null
        ssh()
        assertEquals("Sign In to an unknown Host?", asked.single().title)
        assertEquals(server.user, asked.single().line("Username"))
        assertEquals(server.hostKeyFingerprint(), asked.single().line("Host Key"))
    }

    @Test
    fun `a refused login fails and is in the history`() {
        allow = false
        assertEquals(true, runCatching { ssh() }.isFailure)
        assertEquals(false, history.load().first().signed)
    }

    @Test
    fun `git signs a commit, shown with its command`() {
        run("git", "init", "-q", "repo")
        val git = arrayOf(
            "git", "-C", "repo", "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "gpg.format=ssh",
            "-c", "user.signingkey=${server.dir}/id.pub",
        )
        repeat(2) { run(*git, "commit", "-q", "--allow-empty", "-S", "-m", "signed $it") }
        assertEquals(List(2) { "Sign a Git Commit?" }, asked.map { it.title })
        assertEquals(listOf("signed 0", "signed 1"), asked.map { it.line("Message") })
        assertEquals("t <t@example.com>", asked[1].line("Author"))
        run(*git, "tag", "-s", "v1.0", "-m", "the first", "-m", "with notes")
        val tag = asked.last()
        assertEquals("Sign a Git Tag?" to "v1.0", tag.title to tag.line("Tag"))
        assertEquals("the first (more lines follow)", tag.line("Message"))
        assertEquals("Git Tag", history.load().first().purpose)
        assertTrue(asked[1].reported, asked[1].reported.endsWith("commit -q --allow-empty -S -m signed 1"))
        assertTrue(history.load()[1].command!!.endsWith("-m signed 1"))
        File(server.dir, "signers").writeText("t@example.com ${publicKey.line()}\n")
        run(*git, "-c", "gpg.ssh.allowedSignersFile=${server.dir}/signers", "verify-commit", "HEAD")
    }

    @Test
    fun `a login made by git shows the git command`() {
        run("git", "init", "-q", "repo")
        runCatching {
            run(
                "git", "-C", "repo", "-c",
                "core.sshCommand=ssh -F none -o StrictHostKeyChecking=no -o BatchMode=yes -o UserKnownHostsFile=${server.dir}/known",
                "ls-remote", "ssh://${server.user}@127.0.0.1:${server.port}/caret.git",
            )
        }
        val prompt = asked.first()
        assertEquals("Sign In to github.com?", prompt.title)
        assertTrue(prompt.reported, prompt.reported.startsWith("git -C repo") && "ls-remote" in prompt.reported)
    }

    @Test
    fun `ssh-keygen's other signatures name their purpose`() {
        File(server.dir, "note.txt").writeText("hello")
        run("ssh-keygen", "-q", "-Y", "sign", "-f", "${server.dir}/id.pub", "-n", "file", "${server.dir}/note.txt")
        assertEquals("Sign data for \"file\"?", asked.single().title)
    }
}
