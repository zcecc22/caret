package xyz.frentzel.caret.ssh

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.feature.host.certificateProblem
import xyz.frentzel.caret.ssh.port.SshTimings
import xyz.frentzel.caret.ssh.port.withTimings
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.FaultyLink
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.MainDispatcherRule
import xyz.frentzel.caret.testing.OpenSshServer
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** The client against real OpenSSH `sshd`: key login, an interactive PTY and a jump host. */
@RunWith(Parameterized::class)
class OpenSshCrossCheckTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val sshd = OpenSshServer()

    @get:Rule
    val jumpSshd = OpenSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    @get:Rule
    val link = FaultyLink { sshd.port }

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "caret-test")
    private val auth = AuthMethod.PrivateKey(key.privateKeyPem, null)

    @After
    fun tearDown() {
        trust.close()
        scope.cancel()
    }

    /** Opens a Session, waits for the script's first line, and closes it. Throws what the login threw. */
    private fun signIn(auth: AuthMethod, hops: List<ProxyHop> = emptyList()) = runBlocking {
        val connection = SshConnection(scope, FakeContext(dir.root), backend, {})
        try {
            connection.connect(
                "127.0.0.1", sshd.port, sshd.user, auth, verifierIn(dir.root, gate), cols = 80, rows = 24, hops = hops,
            )
            waitFor(message = "no ready line") {
                runBlocking(Dispatchers.Main) { connection.emulator.screen.transcriptText }.contains(OpenSshServer.READY)
            }
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `a generated key signs in and gets a shell`() {
        sshd.authorize(key.publicKeyLine)
        signIn(auth)
    }

    @Test
    fun `certificates ssh-keygen made sign in for each key type, the bare key not being authorized`() {
        val failures = GeneratedKeyAlgorithm.entries.mapNotNull { algorithm ->
            val subject = generateKeyPair(algorithm, "test")
            val certificate = sshd.signUserCertificate(subject.publicKeyLine, algorithm.name.lowercase())
            runCatching { signIn(AuthMethod.PrivateKey(subject.privateKeyPem, null, certificate)) }
                .exceptionOrNull()?.let { "$algorithm: $it" }
        }
        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun `security keys sign in, as sshd checks sk signatures itself`() {
        val authenticator = xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator()
        val skGate = xyz.frentzel.caret.ssh.fido.SecurityKeyGate(5_000)
        val screen = xyz.frentzel.caret.ssh.fido.SecurityKeyScreen(skGate, authenticator, listOf("123456"))
        try {
            for (credential in listOf(
                authenticator.create(xyz.frentzel.caret.ssh.fido.SK_ED25519),
                authenticator.create(xyz.frentzel.caret.ssh.fido.SK_ECDSA, uvRequired = true),
            )) {
                sshd.authorize(credential.publicKeyLine())
                val skAuth = AuthMethod.PrivateKey(credential.keyFile(), null, securityKey = SecurityKeyAccess(skGate, "yubikey"))
                signIn(skAuth)
            }
        } finally {
            screen.close()
        }
    }

    @Test
    fun `security keys sign in with a certificate, the bare key not being authorized`() {
        skipOn("mina", "MINA has no type for a security key's certificate; the backend that ships is sshj")
        val authenticator = xyz.frentzel.caret.ssh.fido.SoftwareAuthenticator()
        val skGate = xyz.frentzel.caret.ssh.fido.SecurityKeyGate(5_000)
        val screen = xyz.frentzel.caret.ssh.fido.SecurityKeyScreen(skGate, authenticator, listOf("123456"))
        try {
            for (type in listOf(xyz.frentzel.caret.ssh.fido.SK_ED25519, xyz.frentzel.caret.ssh.fido.SK_ECDSA)) {
                val credential = authenticator.create(type)
                val certificate = sshd.signUserCertificate(credential.publicKeyLine(), "sk_$type".filter { it.isLetterOrDigit() })
                assertEquals(null, certificateProblem(certificate, credential.publicKeyLine()))
                signIn(AuthMethod.PrivateKey(credential.keyFile(), null, certificate, securityKey = SecurityKeyAccess(skGate, "yubikey")))
            }
        } finally {
            screen.close()
        }
    }

    @Test
    fun `the fingerprint shown for trust matches ssh-keygen`() {
        sshd.authorize(key.publicKeyLine)
        signIn(auth)
        assertEquals(listOf(sshd.hostKeyFingerprint()), trust.seen.map { it.fingerprint })
    }

    @Test
    fun `a session opens through an OpenSSH jump host`() {
        sshd.authorize(key.publicKeyLine)
        jumpSshd.authorize(key.publicKeyLine)
        val hops = listOf(ProxyHop("127.0.0.1", jumpSshd.port, jumpSshd.user, auth))
        signIn(auth, hops)
    }

    @Test
    fun `an interactive PTY session echoes input and ends cleanly on EOF`() = runBlocking {
        sshd.authorize(key.publicKeyLine)
        val ends = CopyOnWriteArrayList<Boolean>()
        val connection = SshConnection(scope, FakeContext(dir.root), backend, { ends += it })
        try {
            connection.connect(
                "127.0.0.1", sshd.port, sshd.user, auth, verifierIn(dir.root, gate), cols = 80, rows = 24,
            )
            fun screen() = runBlocking(Dispatchers.Main) { connection.emulator.screen.transcriptText }
            waitFor(message = "no ready line") { screen().contains(OpenSshServer.READY) }
            connection.resize(100, 30, 8, 16)
            withContext(Dispatchers.Main) {
                "ping\n".encodeToByteArray().let { connection.write(it, 0, it.size) }
            }
            waitFor(message = "no echo: ${screen()}") { screen().lines().count { it.trim() == "ping" } >= 2 }
            withContext(Dispatchers.Main) { connection.write(byteArrayOf(4), 0, 1) }
            waitFor(message = "no clean end") { ends.isNotEmpty() }
            assertEquals(listOf(true), ends.toList())
        } finally {
            connection.disconnect()
        }
    }

    /**
     * OpenSSH answers `keepalive@openssh.com` with SSH_MSG_REQUEST_FAILURE. That answer must count
     * as alive: a client that waited for a success would drop every healthy idle session.
     */
    @Test
    fun `an idle session stays up, as sshd's failure reply to a keepalive counts as alive`() = runBlocking {
        sshd.authorize(key.publicKeyLine)
        val ends = CopyOnWriteArrayList<Boolean>()
        val connection = SshConnection(scope, FakeContext(dir.root), backend.withTimings(FAST), { ends += it })
        try {
            connection.connect("127.0.0.1", sshd.port, sshd.user, auth, verifierIn(dir.root, gate), cols = 80, rows = 24)
            val deadline = System.nanoTime() + 6_000_000_000
            while (System.nanoTime() < deadline) {
                check(ends.isEmpty()) { "a healthy idle session ended: $ends" }
                Thread.sleep(20)
            }
        } finally {
            connection.disconnect()
        }
    }

    @Test
    fun `a path to sshd that silently stops carrying packets ends the session`() = runBlocking {
        sshd.authorize(key.publicKeyLine)
        val ends = CopyOnWriteArrayList<Boolean>()
        val connection = SshConnection(scope, FakeContext(dir.root), backend.withTimings(FAST), { ends += it })
        try {
            connection.connect("127.0.0.1", link.port, sshd.user, auth, verifierIn(dir.root, gate), cols = 80, rows = 24)
            link.mode = FaultyLink.Mode.BLACKHOLE
            waitFor(timeoutMs = 10_000, message = "a dead path to sshd was never noticed") { ends.isNotEmpty() }
            assertEquals(listOf(false), ends.toList())
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        val FAST = SshTimings(connectTimeoutMs = 2_000, keepAliveIntervalSec = 1, keepAliveMaxMissed = 3)
    }
}
