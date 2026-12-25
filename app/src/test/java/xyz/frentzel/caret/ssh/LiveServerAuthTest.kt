package xyz.frentzel.caret.ssh

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.KiAnswerer
import xyz.frentzel.caret.testing.KiPrompt
import xyz.frentzel.caret.testing.KiRound
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** Every [AuthMethod] against a real SSH server, through the same connect-and-authenticate path the app uses. */
@RunWith(Parameterized::class)
class LiveServerAuthTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val hostGate = HostVerificationGate()
    private val trust = HostKeyAnswerer(hostGate)
    private val client = backend.newClient()

    @After
    fun tearDown() {
        runCatching { client.close() }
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
            SignTarget(Any(), "test"), backend.keyFormats,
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
        assertTrue("$error", error is SshAuthFailed)
        assertEquals(
            "Authentication failed: the server rejected that Username or Password.",
            describeConnectFailure(error!!, AuthMethod.Password("wrong")),
        )
    }

    @Test
    fun `a login by Key is in the Signature history, one by Password isn't`() {
        val history = SignatureHistory(java.io.File(dir.root, "history"))
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "test")
        server.authorize(key.publicKeyLine)
        server.passwords["alice"] = "hunter2"
        listOf(AuthMethod.Password("hunter2"), AuthMethod.PrivateKey(key.privateKeyPem, null)).forEach { auth ->
            backend.newClient().use { ssh ->
                connectAndAuthenticate(
                    ssh, "127.0.0.1", server.port, "alice", auth, verifierIn(dir.root, hostGate),
                    SignTarget(Any(), "alice@nas:22", history), backend.keyFormats,
                )
            }
        }
        val record = history.load().single()
        assertEquals("Authentication to alice@nas:22" to true, record.purpose to record.signed)
        assertEquals(xyz.frentzel.caret.ssh.wire.SshPublicKey.fromLine(key.publicKeyLine)!!.sha256Fingerprint, record.key)
    }

    @Test
    fun `each generated key type signs in by public key`() {
        val failures = GeneratedKeyAlgorithm.entries.mapNotNull { algorithm ->
            val key = generateKeyPair(algorithm, "test")
            server.authorize(key.publicKeyLine)
            val ssh = backend.newClient()
            try {
                connectAndAuthenticate(
                    ssh,
                    "127.0.0.1",
                    server.port,
                    "alice",
                    AuthMethod.PrivateKey(key.privateKeyPem, null),
                    verifierIn(dir.root, hostGate),
                    SignTarget(Any(), "test"), backend.keyFormats,
                )
                null
            } catch (e: Exception) {
                "$algorithm: $e"
            } finally {
                ssh.close()
            }
        }
        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun `a certificate signs in for each key type, the bare key not being authorized`() {
        val ca = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        server.trustedUserCas += ca.public
        val failures = GeneratedKeyAlgorithm.entries.mapNotNull { algorithm ->
            val key = generateKeyPair(algorithm, "test")
            val certificate = KeyImportCertificateTest().signCertificate(key.publicKeyLine, opensshPublicKeyLine(ca.public), ca.private, listOf("alice"))
            val ssh = backend.newClient()
            try {
                connectAndAuthenticate(
                    ssh,
                    "127.0.0.1",
                    server.port,
                    "alice",
                    AuthMethod.PrivateKey(key.privateKeyPem, null, certificate),
                    verifierIn(dir.root, hostGate),
                    SignTarget(Any(), "test"), backend.keyFormats,
                )
                null
            } catch (e: Exception) {
                "$algorithm: $e"
            } finally {
                ssh.close()
            }
        }
        assertEquals(server.offeredKeys.map { it.javaClass.simpleName + " " + it.algorithm }.toString(), emptyList<String>(), failures)
    }

    @Test
    fun `a key the server does not know is rejected`() {
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "test")
        val error = runCatching { connect("alice", AuthMethod.PrivateKey(key.privateKeyPem, null)) }.exceptionOrNull()
        assertTrue("$error", error is SshAuthFailed)
    }

    @Test
    fun `keyboard-interactive answers a one-time code`() {
        server.keyboardInteractive = listOf(KiRound(listOf(KiPrompt("Verification code: ", false, "123456"))))
        val kiGate = KeyboardInteractiveGate()
        KiAnswerer(kiGate, mapOf("Verification code: " to "123456")).use { answerer ->
            connect("alice", AuthMethod.KeyboardInteractive(kiGate.newPrompter()))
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
            connect("alice", AuthMethod.KeyboardInteractive(kiGate.newPrompter()))
            assertTrue(client.isAuthenticated)
        }
    }

    @Test
    fun `a wrong keyboard-interactive answer is rejected`() {
        server.keyboardInteractive = listOf(KiRound(listOf(KiPrompt("Verification code: ", false, "123456"))))
        val kiGate = KeyboardInteractiveGate()
        KiAnswerer(kiGate, mapOf("Verification code: " to "000000")).use {
            val auth = AuthMethod.KeyboardInteractive(kiGate.newPrompter())
            val error = runCatching { connect("alice", auth) }.exceptionOrNull()
            assertTrue("$error", error is SshAuthFailed)
            assertEquals(
                "Authentication failed: the server rejected that response.",
                describeConnectFailure(error!!, auth),
            )
        }
    }

    @Test
    fun `the server's pre-login banner reaches the client`() {
        server.passwords["alice"] = "hunter2"
        server.setBanner("Authorised use only\n")
        connect("alice", AuthMethod.Password("hunter2"))
        waitFor(message = "no banner") { client.banner.isNotEmpty() }
        assertEquals("Authorised use only\r\n", bannerForTerminal(client.banner))
    }
}
