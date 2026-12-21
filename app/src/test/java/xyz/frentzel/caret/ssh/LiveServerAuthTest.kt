package xyz.frentzel.caret.ssh

import net.schmizz.sshj.userauth.UserAuthException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.KiAnswerer
import xyz.frentzel.caret.testing.KiPrompt
import xyz.frentzel.caret.testing.KiRound
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** Every [AuthMethod] against a real SSH server, through the same connect-and-authenticate path the app uses. */
class LiveServerAuthTest {
    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val hostGate = HostVerificationGate()
    private val trust = HostKeyAnswerer(hostGate)
    private val client = newSshClient()

    @After
    fun tearDown() {
        runCatching { client.disconnect() }
        trust.close()
    }

    private fun connect(username: String, auth: AuthMethod) =
        connectAndAuthenticate(
            client,
            "127.0.0.1",
            server.port,
            username,
            auth,
            verifierIn(dir.root, hostGate),
            SignTarget(Any(), "test"),
        )

    @Test
    fun `a correct password signs in`() {
        server.passwords["alice"] = "hunter2"
        connect("alice", AuthMethod.Password("hunter2"))
        assertTrue(client.isAuthenticated)
    }

    @Test
    fun `a wrong password is rejected with the friendly message`() {
        server.passwords["alice"] = "hunter2"
        val error = runCatching { connect("alice", AuthMethod.Password("wrong")) }.exceptionOrNull()
        assertTrue("$error", error is UserAuthException)
        assertEquals(
            "Authentication failed - the server rejected that username or password.",
            describeConnectFailure(error!!, AuthMethod.Password("wrong")),
        )
    }

    @Test
    fun `each generated key type signs in by public key`() {
        val failures = GeneratedKeyAlgorithm.entries.mapNotNull { algorithm ->
            val key = generateKeyPair(algorithm, "test")
            server.authorize(key.publicKeyLine)
            val ssh = newSshClient()
            try {
                connectAndAuthenticate(
                    ssh,
                    "127.0.0.1",
                    server.port,
                    "alice",
                    AuthMethod.PrivateKey(key.privateKeyPem, null),
                    verifierIn(dir.root, hostGate),
                    SignTarget(Any(), "test"),
                )
                null
            } catch (e: Exception) {
                "$algorithm: $e"
            } finally {
                ssh.disconnect()
            }
        }
        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun `a key the server does not know is rejected`() {
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "test")
        val error = runCatching { connect("alice", AuthMethod.PrivateKey(key.privateKeyPem, null)) }.exceptionOrNull()
        assertTrue("$error", error is UserAuthException)
    }

    @Test
    fun `keyboard-interactive answers a one-time code`() {
        server.keyboardInteractive = listOf(KiRound(listOf(KiPrompt("Verification code: ", false, "123456"))))
        val kiGate = KeyboardInteractiveGate()
        KiAnswerer(kiGate, mapOf("Verification code: " to "123456")).use { answerer ->
            connect("alice", AuthMethod.KeyboardInteractive(kiGate.newProvider()))
            assertTrue(client.isAuthenticated)
            assertEquals(1, answerer.seen.size)
        }
    }

    @Test
    fun `keyboard-interactive survives a password round and an empty final round, as OpenSSH PAM sends`() {
        server.keyboardInteractive = listOf(
            KiRound(listOf(KiPrompt("Password: ", false, "hunter2"))),
            KiRound(listOf(KiPrompt("Verification code: ", false, "123456"))),
            KiRound(emptyList()),
        )
        val kiGate = KeyboardInteractiveGate()
        KiAnswerer(kiGate, mapOf("Password: " to "hunter2", "Verification code: " to "123456")).use {
            connect("alice", AuthMethod.KeyboardInteractive(kiGate.newProvider()))
            assertTrue(client.isAuthenticated)
        }
    }

    @Test
    fun `a wrong keyboard-interactive answer is rejected`() {
        server.keyboardInteractive = listOf(KiRound(listOf(KiPrompt("Verification code: ", false, "123456"))))
        val kiGate = KeyboardInteractiveGate()
        KiAnswerer(kiGate, mapOf("Verification code: " to "000000")).use {
            val auth = AuthMethod.KeyboardInteractive(kiGate.newProvider())
            val error = runCatching { connect("alice", auth) }.exceptionOrNull()
            assertTrue("$error", error is UserAuthException)
            assertEquals(
                "Authentication failed - the server rejected that response.",
                describeConnectFailure(error!!, auth),
            )
        }
    }

    @Test
    fun `the server's pre-login banner reaches the client`() {
        server.passwords["alice"] = "hunter2"
        server.setBanner("Authorised use only\n")
        connect("alice", AuthMethod.Password("hunter2"))
        waitFor(message = "no banner") { client.userAuth.banner?.isNotEmpty() == true }
        assertEquals("Authorised use only\r\n", bannerForTerminal(client.userAuth.banner))
    }
}
