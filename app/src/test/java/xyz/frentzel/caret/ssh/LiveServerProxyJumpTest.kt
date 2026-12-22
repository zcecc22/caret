package xyz.frentzel.caret.ssh

import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.verifierIn
import xyz.frentzel.caret.testing.waitFor

/** ProxyJump chains through real servers: each hop authenticates for real and forwards `direct-tcpip`. */
@RunWith(Parameterized::class)
class LiveServerProxyJumpTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val outer = TestSshServer()

    @get:Rule
    val inner = TestSshServer()

    @get:Rule
    val target = TestSshServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val finalSsh = backend.newClient()

    @After
    fun tearDown() {
        runCatching { finalSsh.close() }
        trust.close()
    }

    private fun hop(server: TestSshServer, user: String) =
        ProxyHop("127.0.0.1", server.port, user, AuthMethod.Password("pw-$user"))

    private fun chain(hops: List<ProxyHop>, targetPassword: String = "pw-carol") =
        connectChainAndAuthenticate(
            backend, finalSsh, hops, "127.0.0.1", target.port, "carol",
            AuthMethod.Password(targetPassword), verifierIn(dir.root, gate),
        )

    @Test
    fun `one jump host reaches the target, and every host key is checked`() {
        outer.passwords["alice"] = "pw-alice"
        target.passwords["carol"] = "pw-carol"
        val resources = chain(listOf(hop(outer, "alice")))
        assertTrue(finalSsh.isAuthenticated)
        assertEquals(
            setOf(outer.port, target.port).map { "[127.0.0.1]:$it" }.toSet(),
            trust.seen.map { it.hostname }.toSet(),
        )
        finalSsh.close()
        resources.disconnect()
        waitFor(message = "jump session left open") { outer.openSessions == 0 && target.openSessions == 0 }
    }

    @Test
    fun `two jump hosts chain in order`() {
        outer.passwords["alice"] = "pw-alice"
        inner.passwords["bob"] = "pw-bob"
        target.passwords["carol"] = "pw-carol"
        val resources = chain(listOf(hop(outer, "alice"), hop(inner, "bob")))
        assertTrue(finalSsh.isAuthenticated)
        assertEquals(1, outer.openSessions)
        assertEquals(1, inner.openSessions)
        finalSsh.close()
        resources.disconnect()
        waitFor(message = "hops left open") { outer.openSessions + inner.openSessions + target.openSessions == 0 }
    }

    @Test
    fun `a target that refuses the login leaves no jump session behind`() {
        outer.passwords["alice"] = "pw-alice"
        inner.passwords["bob"] = "pw-bob"
        target.passwords["carol"] = "pw-carol"
        val error = runCatching { chain(listOf(hop(outer, "alice"), hop(inner, "bob")), "wrong") }.exceptionOrNull()
        assertTrue("$error", error is SshAuthFailed)
        finalSsh.close()
        waitFor(message = "hops left open") { outer.openSessions + inner.openSessions + target.openSessions == 0 }
    }

    @Test
    fun `a jump host that refuses the login stops the chain there`() {
        outer.passwords["alice"] = "other"
        target.passwords["carol"] = "pw-carol"
        val error = runCatching { chain(listOf(hop(outer, "alice"))) }.exceptionOrNull()
        assertTrue("$error", error is SshAuthFailed)
        assertEquals(0, target.passwordChecks.get())
        waitFor(message = "jump session left open") { outer.openSessions == 0 }
    }
}
