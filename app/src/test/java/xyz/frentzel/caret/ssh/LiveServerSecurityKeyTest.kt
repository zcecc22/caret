package xyz.frentzel.caret.ssh

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.fido.SK_ECDSA
import xyz.frentzel.caret.ssh.fido.SK_ED25519
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.fido.SecurityKeyPrompt
import xyz.frentzel.caret.ssh.fido.SecurityKeyScreen
import xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn

/** `sk-*` keys against a real server, signed by a software authenticator through the app's gate and signer. */
@RunWith(Parameterized::class)
class LiveServerSecurityKeyTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val jump = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val hostGate = HostVerificationGate()
    private val trust = HostKeyAnswerer(hostGate)
    private val client = backend.newClient()
    private val authenticator = SoftwareAuthenticator()
    private val gate = SecurityKeyGate(5_000)
    private var screen: SecurityKeyScreen? = null

    @After
    fun tearDown() {
        runCatching { client.close() }
        trust.close()
        screen?.close()
    }

    private fun serve(vararg pins: String) {
        screen = SecurityKeyScreen(gate, authenticator, pins.toList())
    }

    private fun auth(credential: SoftwareAuthenticator.Credential) =
        AuthMethod.PrivateKey(credential.keyFile(), null, securityKey = SecurityKeyAccess(gate, "yubikey"))

    private fun connect(auth: AuthMethod) =
        connectAndAuthenticate(client, "127.0.0.1", server.port, "alice", auth, verifierIn(dir.root, hostGate), SignTarget(Any(), "test"), backend.keyFormats)

    @Test
    fun `an sk-ed25519 and an sk-ecdsa key both sign in`() {
        serve()
        for (type in listOf(SK_ED25519, SK_ECDSA)) {
            val credential = authenticator.create(type)
            server.authorize(credential.publicKeyLine())
            val ssh = backend.newClient()
            try {
                connectAndAuthenticate(ssh, "127.0.0.1", server.port, "alice", auth(credential), verifierIn(dir.root, hostGate), SignTarget(Any(), "t"), backend.keyFormats)
                assertTrue(type, ssh.isAuthenticated)
            } finally {
                ssh.close()
            }
        }
    }

    @Test
    fun `a verify-required key signs in after the PIN`() {
        serve("123456")
        val credential = authenticator.create(SK_ED25519, uvRequired = true)
        server.authorize(credential.publicKeyLine())
        connect(auth(credential))
        assertTrue(client.isAuthenticated)
        assertEquals(listOf(0x05), authenticator.lastFlags.toList())
        // Over NFC, a PIN asked for once connected is typed while holding the key to the phone.
        assertEquals("the PIN comes before the key", listOf(1), screen!!.pinsAskedBeforeConnect.toList())
    }

    @Test
    fun `a wrong PIN is asked for again, with the attempts left`() {
        serve("000000", "123456")
        val credential = authenticator.create(SK_ED25519, uvRequired = true)
        server.authorize(credential.publicKeyLine())
        connect(auth(credential))
        assertTrue(client.isAuthenticated)
        val asked = screen!!.prompts.filterIsInstance<SecurityKeyPrompt.Pin>()
        assertEquals(listOf(null to false, 7 to true), asked.map { it.retries to it.wrong })
    }

    @Test
    fun `a downloaded resident key signs in`() {
        serve("123456", "123456")
        authenticator.create(SK_ECDSA, resident = true, uvRequired = true, userName = "alice")
        val resident = xyz.frentzel.caret.ssh.fido.downloadResidentKeys(gate, "yubikey").single()
        server.authorize(resident.publicKeyLine)
        connect(AuthMethod.PrivateKey(resident.privateKeyText, null, securityKey = SecurityKeyAccess(gate, "yubikey")))
        assertTrue(client.isAuthenticated)
    }

    @Test
    fun `a cancelled PIN fails the login cleanly, and retrying on a backoff is pointless`() {
        serve()
        val credential = authenticator.create(SK_ED25519, uvRequired = true)
        server.authorize(credential.publicKeyLine())
        val auth = auth(credential)
        val error = runCatching { connect(auth) }.exceptionOrNull()
        assertTrue("$error", error is SshAuthFailed)
        assertEquals("Signing in with the Security Key was cancelled.", describeConnectFailure(error!!, auth))
        assertTrue(error.makesRetryPointless())
    }

    @Test
    fun `with Caret off screen the login says it needs the security key`() {
        val credential = authenticator.create(SK_ED25519)
        server.authorize(credential.publicKeyLine())
        val auth = auth(credential)
        val error = runCatching { connect(auth) }.exceptionOrNull()!!
        assertEquals(
            "Signing in needs your Security Key and Caret wasn't on screen to ask for it.",
            describeConnectFailure(error, auth),
        )
        assertTrue(error.makesRetryPointless())
    }

    @Test
    fun `a security key signs in at a jump host and at the target`() {
        serve()
        val jumpKey = authenticator.create(SK_ED25519)
        val targetKey = authenticator.create(SK_ECDSA)
        jump.authorize(jumpKey.publicKeyLine())
        server.authorize(targetKey.publicKeyLine())
        val resources = connectChainAndAuthenticate(
            backend,
            client,
            listOf(ProxyHop("127.0.0.1", jump.port, "bob", auth(jumpKey))),
            "127.0.0.1", server.port, "alice", auth(targetKey), verifierIn(dir.root, hostGate),
        )
        assertTrue(client.isAuthenticated)
        assertEquals(2, authenticator.assertions.get())
        client.close()
        resources.disconnect()
    }
}
