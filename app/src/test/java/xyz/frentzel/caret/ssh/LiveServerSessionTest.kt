package xyz.frentzel.caret.ssh

import com.termux.terminal.TerminalEmulator
import java.security.Signature
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.SilentServer
import xyz.frentzel.caret.testing.TestShell
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.newEcKeyPair
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** One interactive [SshConnection] (PTY, shell, emulator, agent) against a real SSH server. */
@RunWith(Parameterized::class)
class LiveServerSessionTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val jump = TestSshServer()

    @get:Rule
    val silent = SilentServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val disconnects = CopyOnWriteArrayList<Boolean>()
    private val refusals = CopyOnWriteArrayList<Unit>()
    private var away: xyz.frentzel.caret.testing.FakeAwayNotice? = null
    private val announced = CopyOnWriteArrayList<SignPrompt>()
    private val connection by lazy {
        SshConnection(
            scope, FakeContext(dir.root), backend, { disconnects += it }, { refusals += Unit },
            awayNotice = { prompt -> away?.also { announced += prompt } },
        )
    }

    @After
    fun tearDown() {
        connection.disconnect()
        trust.close()
        scope.cancel()
    }

    private suspend fun connect(
        hops: List<ProxyHop> = emptyList(),
        agentKeys: List<AgentKey> = emptyList(),
    ) {
        server.passwords["alice"] = "hunter2"
        connection.connect(
            "127.0.0.1", server.port, "alice", AuthMethod.Password("hunter2"),
            verifierIn(dir.root, gate), cols = 80, rows = 24,
            hops = hops, agentKeys = agentKeys,
        )
    }

    private fun screenText(): String = runBlocking(Dispatchers.Main) {
        connection.emulator.screen.transcriptText
    }

    @Test
    fun `a shell gets an xterm PTY of the measured size and its output reaches the emulator`() = runBlocking {
        connect()
        val shell = server.awaitShell()
        assertEquals("xterm-256color", shell.env["TERM"])
        assertEquals(80 to 24, shell.sizes.first())
        waitFor(message = "prompt never drawn") { screenText().contains(TestShell.PROMPT.trim()) }
    }

    @Test
    fun `typed input reaches the server in order`() = runBlocking {
        connect()
        val shell = server.awaitShell()
        withContext(Dispatchers.Main) {
            "echo one\n".encodeToByteArray().let { connection.write(it, 0, it.size) }
            "echo two\n".encodeToByteArray().let { connection.write(it, 0, it.size) }
        }
        waitFor(message = "input never arrived") { shell.receivedText().contains("echo two\n") }
        assertEquals("echo one\necho two\n", shell.receivedText())
    }

    @Test
    fun `a resize reaches the server as a window change`() = runBlocking {
        connect()
        val shell = server.awaitShell()
        connection.resize(120, 40, 10, 20)
        waitFor(message = "no window change") { shell.sizes.last() == 120 to 40 }
    }

    @Test
    fun `exit on the server reports a clean end and closes the connection`() = runBlocking {
        connect()
        val shell = server.awaitShell()
        // The prompt first: exiting before the shell has printed it would leave nothing to keep.
        waitFor(message = "prompt never drawn") { screenText().contains(TestShell.PROMPT.trim()) }
        shell.exit(0)
        waitFor(message = "no disconnect reported") { disconnects.isNotEmpty() }
        assertEquals("disconnect reports", listOf(true), disconnects.toList())
        waitFor(message = "transport left open after exit") { server.openSessions == 0 }
        // The last screen stays readable after the shell has gone.
        assertTrue("screen cleared after exit", screenText().contains(TestShell.PROMPT.trim()))
    }

    @Test
    fun `a dropped connection reports an unclean end`() = runBlocking {
        connect()
        server.awaitShell()
        server.dropAllSessions()
        waitFor(message = "no disconnect reported") { disconnects.isNotEmpty() }
        assertEquals(listOf(false), disconnects.toList())
    }

    @Test
    fun `closing the tab closes the server session without reporting a drop`() = runBlocking {
        connect()
        server.awaitShell()
        connection.disconnect()
        waitFor(message = "session left open") { server.openSessions == 0 }
        assertEquals(emptyList<Boolean>(), disconnects.toList())
    }

    @Test
    fun `closing the tab while the target is logging in leaves nothing open`() = runBlocking {
        val held = CountDownLatch(1)
        server.passwordGate = held
        val attempt = async(Dispatchers.IO) { runCatching { connect() } }
        waitFor(message = "login never reached the server") { server.passwordChecks.get() > 0 }
        connection.disconnect()
        held.countDown()
        assertTrue(attempt.await().isFailure)
        waitFor(message = "session left open") { server.openSessions == 0 }
        assertEquals(emptyList<TestShell>(), server.shells.toList())
    }

    @Test
    fun `closing the tab while a jump host is logging in leaves nothing open`() = runBlocking {
        jump.passwords["bob"] = "pw-bob"
        val held = CountDownLatch(1)
        jump.passwordGate = held
        val hops = listOf(ProxyHop("127.0.0.1", jump.port, "bob", AuthMethod.Password("pw-bob")))
        val attempt = async(Dispatchers.IO) { runCatching { connect(hops) } }
        waitFor(message = "jump login never started") { jump.passwordChecks.get() > 0 }
        connection.disconnect()
        held.countDown()
        assertTrue("connect must fail once closed", attempt.await().isFailure)
        waitFor(message = "jump or target left open") { jump.openSessions == 0 && server.openSessions == 0 }
        assertEquals(emptyList<TestShell>(), server.shells.toList())
    }

    @Test(timeout = 15_000)
    fun `closing the tab while a jump host never answers ends the attempt`() = runBlocking {
        val hops = listOf(ProxyHop("127.0.0.1", silent.port, "bob", AuthMethod.Password("pw")))
        val attempt = async(Dispatchers.IO) { runCatching { connect(hops) } }
        waitFor(message = "never reached the jump host") { silent.connections > 0 }
        connection.disconnect()
        assertTrue("connect must fail once closed", attempt.await().isFailure)
    }

    @Test
    fun `the cursor is a blinking bar until the server's program changes its shape`() = runBlocking {
        connect()
        val shell = server.awaitShell()
        val emulator = connection.emulator
        assertEquals(TerminalEmulator.TERMINAL_CURSOR_STYLE_BAR, emulator.cursorStyle)
        withContext(Dispatchers.Main) {
            emulator.setCursorBlinkState(false)
            assertFalse("the off half of a blink still shows the cursor", emulator.shouldCursorBeVisible())
            emulator.setCursorBlinkState(true)
            assertTrue(emulator.shouldCursorBeVisible())
        }
        shell.send("\u001b[2 q")
        waitFor(message = "the shape never changed") { emulator.cursorStyle == TerminalEmulator.TERMINAL_CURSOR_STYLE_BLOCK }
    }

    @Test
    fun `a forwarded agent lists the key and signs with it`() = runBlocking {
        val keyPair = newEcKeyPair()
        val key = AgentKey(keyPair.private, keyPair.public, "phone key")
        connect(agentKeys = listOf(key))
        val agent = server.agentFor(server.awaitShell())
        val identities = agent.identities.toList()
        assertEquals(listOf("phone key"), identities.map { it.value })
        val data = "challenge".encodeToByteArray()
        val signed = agent.sign(null, identities.single().key, "ecdsa-sha2-nistp256", data)
        assertTrue(verifyEcdsa(keyPair.public, data, signed.value))
        assertEquals(emptyList<Unit>(), refusals.toList())
    }

    @Test
    fun `a forwarded security key signs with a touch, and the signature verifies`() = runBlocking {
        val authenticator = xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator()
        val skGate = xyz.frentzel.caret.ssh.fido.SecurityKeyGate(5_000)
        val screen = xyz.frentzel.caret.ssh.fido.SecurityKeyScreen(skGate, authenticator)
        try {
            val credentials = listOf(
                authenticator.create(xyz.frentzel.caret.ssh.fido.SK_ED25519),
                authenticator.create(xyz.frentzel.caret.ssh.fido.SK_ECDSA),
            )
            val keys = credentials.mapIndexed { i, credential ->
                backend.keyFormats.agentKeyFrom(
                    AuthMethod.PrivateKey(credential.keyFile(), null, securityKey = SecurityKeyAccess(skGate, "yubikey $i")),
                    "yubikey $i",
                )
            }
            connect(agentKeys = keys)
            val agent = server.agentFor(server.awaitShell())
            val identities = agent.identities.toList()
            assertEquals(listOf("yubikey 0", "yubikey 1"), identities.map { it.value })
            val data = "challenge".encodeToByteArray()
            credentials.forEachIndexed { i, credential ->
                val signed = agent.sign(null, identities[i].key, credential.type, data)
                val blob = net.schmizz.sshj.common.Buffer.PlainBuffer().putString(credential.type).putRawBytes(signed.value).compactData
                val publicKey = xyz.frentzel.caret.ssh.wire.SshPublicKey.fromLine(credential.publicKeyLine())!!
                assertTrue(credential.type, xyz.frentzel.caret.ssh.sign.verifySshSignature(publicKey, data, blob))
            }
            assertEquals(2, authenticator.assertions.get())
            assertEquals(
                (0..1).map { listOf("Unidentified Signature Request", "Unidentified data", "Key: yubikey $it") },
                screen.connectLabels.map { label -> label.lines().let { listOf(it[0], it[1], it.last()) } },
            )
        } finally {
            screen.close()
        }
    }

    @Test
    fun `a forwarded security key with Caret off screen refuses the signature and keeps the session`() = runBlocking {
        val authenticator = xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator()
        val skGate = xyz.frentzel.caret.ssh.fido.SecurityKeyGate(5_000)
        val credential = authenticator.create(xyz.frentzel.caret.ssh.fido.SK_ED25519)
        val key = backend.keyFormats.agentKeyFrom(
            AuthMethod.PrivateKey(credential.keyFile(), null, securityKey = SecurityKeyAccess(skGate, "yubikey")),
            "yubikey",
        )
        connect(agentKeys = listOf(key))
        val agent = server.agentFor(server.awaitShell())
        val identity = agent.identities.single().key
        assertTrue(runCatching { agent.sign(null, identity, credential.type, "x".encodeToByteArray()) }.isFailure)
        assertEquals(0, authenticator.assertions.get())
        assertEquals("the refusal must not drop the session", emptyList<Boolean>(), disconnects.toList())
        assertEquals(1, server.openSessions)
    }

    @Test
    fun `a server that refuses agent forwarding still connects, and says so once`() = runBlocking {
        skipOn("mina", "MINA's client sends auth-agent-req without want-reply, so it never hears the refusal")
        server.allowAgent = false
        val keyPair = newEcKeyPair()
        connect(agentKeys = listOf(AgentKey(keyPair.private, keyPair.public, "phone key")))
        assertNotNull(server.awaitShell())
        assertEquals(1, refusals.size)
    }

    @Test
    fun `a signature the user declines is refused to the server`() = runBlocking {
        val signGate = SignatureGate()
        val screen = scope.launch { signGate.serve { false } }
        val keyPair = newEcKeyPair()
        val key = AgentKey(keyPair.private, keyPair.public, "phone key", SignApproval(signGate, "phone key"))
        connect(agentKeys = listOf(key))
        val agent = server.agentFor(server.awaitShell())
        val identity = agent.identities.single().key
        val result = runCatching { agent.sign(null, identity, "ecdsa-sha2-nistp256", byteArrayOf(1, 2, 3)) }
        assertTrue("a declined signature must not be returned", result.isFailure)
        screen.cancel()
    }

    @Test
    fun `a signature asked for off the screen waits for Caret to open, and the Session stays up`() = runBlocking {
        val notice = xyz.frentzel.caret.testing.FakeAwayNotice().also { away = it }
        val signGate = SignatureGate()
        val keyPair = newEcKeyPair()
        connect(agentKeys = listOf(AgentKey(keyPair.private, keyPair.public, "phone key", SignApproval(signGate, "phone key"))))
        val agent = server.agentFor(server.awaitShell())
        val identity = agent.identities.single().key
        val data = byteArrayOf(1, 2, 3)
        val signing = scope.async(Dispatchers.IO) { agent.sign(null, identity, "ecdsa-sha2-nistp256", data).value }
        waitFor(message = "no notice") { notice.events.isNotEmpty() }
        assertTrue("signed with nobody there", signing.isActive)
        val asked = CopyOnWriteArrayList<SignPrompt>()
        val screen = scope.launch { signGate.serve { asked += it; true } }
        assertTrue(verifyEcdsa(keyPair.public, data, signing.await()))
        assertEquals("told one thing and asked another", announced.toList(), asked.toList())
        assertEquals(listOf("begin", "end"), notice.events.toList())
        assertSessionWorks()
        screen.cancel()
    }

    /** Signs [times] commits through the forwarded agent, with a Key that asks. What was shown each time. */
    private suspend fun signCommits(times: Int, confirm: Boolean = true): List<SignPrompt> {
        val signGate = SignatureGate()
        val asked = CopyOnWriteArrayList<SignPrompt>()
        val screen = scope.launch { signGate.serve { p -> if (p.title != "probe") asked += p; true } }
        waitFor(message = "no screen") { signGate.confirm(Any(), SignPrompt("probe", "")) == null }
        val keyPair = newEcKeyPair()
        connect(agentKeys = listOf(AgentKey(keyPair.private, keyPair.public, "phone key", SignApproval(signGate, "phone key").takeIf { confirm })))
        val agent = server.agentFor(server.awaitShell())
        val identity = agent.identities.single().key
        repeat(times) { i ->
            val data = "SSHSIG".toByteArray() + xyz.frentzel.caret.ssh.wire.SshWireWriter()
                .string("git").string("").string("sha256").string(ByteArray(32) { i.toByte() }).bytes()
            assertTrue(verifyEcdsa(keyPair.public, data, agent.sign(null, identity, "ecdsa-sha2-nistp256", data).value))
        }
        screen.cancel()
        return asked
    }

    /** The Session must outlive whatever the server did with the lookup. */
    private suspend fun assertSessionWorks() {
        val shell = server.awaitShell()
        withContext(Dispatchers.Main) { "still here\n".encodeToByteArray().let { connection.write(it, 0, it.size) } }
        waitFor(message = "input never arrived") { "still here" in shell.receivedText() }
        assertEquals(emptyList<Boolean>(), disconnects.toList())
    }

    @Test
    fun `every request asks, with the command the server is running`() = runBlocking {
        server.answerTo = "  10   9    00:01 git commit -S -m x\n  11  10    00:00 ssh-keygen -Y sign -n git\n"
        val asked = signCommits(times = 2)
        assertEquals(2, asked.size)
        assertEquals("Signature Request" to "Git data", asked[0].title to asked[0].subtitle)
        assertEquals(
            listOf(
                "Command: git commit -S -m x", "Process: ssh-keygen -Y sign -n git",
                "Requested by: 127.0.0.1 (also reported the command)", "Key: phone key",
            ),
            asked[0].description!!.lines(),
        )
        assertEquals(List(2) { LIST_PROCESSES }, server.commands.toList())
        assertSessionWorks()
    }

    private fun assertAskedWithoutACommand() = runBlocking {
        val asked = signCommits(times = 2)
        assertEquals(List(2) { "Command: unknown" }, asked.map { it.description!!.lines().first() })
        assertEquals("not tried again", 1, server.commands.size)
        assertSessionWorks()
    }

    @Test
    fun `a server that refuses commands gets one, and the prompt still comes`() {
        server.answerTo = null
        assertAskedWithoutACommand()
    }

    @Test
    fun `a server that runs something else instead gets one command, and the prompt still comes`() {
        server.answerTo = "This account is for backups only.\n"
        assertAskedWithoutACommand()
    }

    @Test
    fun `a server that prints nothing gets one command, and the prompt still comes`() {
        server.answerTo = ""
        assertAskedWithoutACommand()
    }

    @Test(timeout = 20_000)
    fun `a server that never answers holds a request for two seconds, once`() = runBlocking {
        server.answerTo = xyz.frentzel.caret.testing.SILENCE
        val started = System.nanoTime()
        assertEquals(3, signCommits(times = 3).size)
        assertTrue("waited more than once", (System.nanoTime() - started) / 1_000_000 < 6_000)
        assertSessionWorks()
    }

    @Test
    fun `a Key that doesn't ask runs nothing on the server`() = runBlocking {
        server.answerTo = ""
        assertEquals(0, signCommits(times = 1, confirm = false).size)
        assertEquals(emptyList<String>(), server.commands.toList())
    }

    @Test
    fun `agent channels stop being served once the tab closes`() = runBlocking {
        val keyPair = newEcKeyPair()
        connect(agentKeys = listOf(AgentKey(keyPair.private, keyPair.public, "phone key")))
        val shell = server.awaitShell()
        connection.disconnect()
        waitFor(message = "session left open") { server.openSessions == 0 }
        assertFalse(runCatching { server.agentFor(shell).identities.toList() }.isSuccess)
    }
}

/** SSH's ECDSA signature blob is `mpint r, mpint s`; the JDK verifies DER. */
private fun verifyEcdsa(publicKey: java.security.PublicKey, data: ByteArray, sshSignature: ByteArray): Boolean {
    val buffer = net.schmizz.sshj.common.Buffer.PlainBuffer(sshSignature)
    val r = buffer.readMPInt()
    val s = buffer.readMPInt()
    val der = org.bouncycastle.asn1.DERSequence(
        arrayOf(org.bouncycastle.asn1.ASN1Integer(r), org.bouncycastle.asn1.ASN1Integer(s)),
    ).encoded
    return Signature.getInstance("SHA256withECDSA").run {
        initVerify(publicKey)
        update(data)
        verify(der)
    }
}
