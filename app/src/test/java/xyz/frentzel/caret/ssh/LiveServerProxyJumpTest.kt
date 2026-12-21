package xyz.frentzel.caret.ssh

import net.schmizz.sshj.userauth.UserAuthException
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
class LiveServerProxyJumpTest {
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
    private val finalSsh = newSshClient()

    @After
    fun tearDown() {
        runCatching { finalSsh.disconnect() }
        trust.close()
    }

    private fun hop(server: TestSshServer, user: String) =
        ProxyHop("127.0.0.1", server.port, user, AuthMethod.Password("pw-$user"))

    private fun chain(hops: List<ProxyHop>, targetPassword: String = "pw-carol") =
        connectChainAndAuthenticate(
            finalSsh, hops, "127.0.0.1", target.port, "carol",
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
        finalSsh.disconnect()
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
        finalSsh.disconnect()
        resources.disconnect()
        waitFor(message = "hops left open") { outer.openSessions + inner.openSessions + target.openSessions == 0 }
    }

    @Test
    fun `a target that refuses the login leaves no jump session behind`() {
        outer.passwords["alice"] = "pw-alice"
        inner.passwords["bob"] = "pw-bob"
        target.passwords["carol"] = "pw-carol"
        val error = runCatching { chain(listOf(hop(outer, "alice"), hop(inner, "bob")), "wrong") }.exceptionOrNull()
        assertTrue("$error", error is UserAuthException)
        finalSsh.disconnect()
        waitFor(message = "hops left open") { outer.openSessions + inner.openSessions + target.openSessions == 0 }
    }

    @Test
    fun `a jump host that refuses the login stops the chain there`() {
        outer.passwords["alice"] = "other"
        target.passwords["carol"] = "pw-carol"
        val error = runCatching { chain(listOf(hop(outer, "alice"))) }.exceptionOrNull()
        assertTrue("$error", error is UserAuthException)
        assertEquals(0, target.passwordChecks.get())
        waitFor(message = "jump session left open") { outer.openSessions == 0 }
    }
}
