package xyz.frentzel.caret.ssh

import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import xyz.frentzel.caret.testing.EachBackend
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.testing.FakeContext
import xyz.frentzel.caret.testing.HostKeyAnswerer
import xyz.frentzel.caret.testing.SilentServer
import xyz.frentzel.caret.testing.TestSshServer
import xyz.frentzel.caret.testing.waitFor
import java.io.File

/**
 * [RemoteExec] and [KeyEnrolment] against a real server whose `exec` runs `/bin/sh` in a scratch
 * home, so enrolment edits a real `authorized_keys`.
 */
@RunWith(Parameterized::class)
class LiveServerRemoteExecTest(backendName: String) : EachBackend(backendName) {
    @get:Rule
    val server = TestSshServer()

    @get:Rule
    val jump = TestSshServer()

    @get:Rule
    val silent = SilentServer()

    @get:Rule
    val dir = TemporaryFolder()

    private val gate = HostVerificationGate()
    private val trust = HostKeyAnswerer(gate)
    private val exec by lazy { RemoteExec(FakeContext(dir.root), backend, gate, KeyboardInteractiveGate()) }
    private val password = AuthMethod.Password("hunter2")
    private val authorizedKeys get() = File(server.home, ".ssh/authorized_keys")

    @After
    fun tearDown() = trust.close()

    private fun run(command: String, hops: List<ProxyHop> = emptyList(), auth: AuthMethod = password) =
        runBlocking { exec.runCapture("test", "127.0.0.1", server.port, "alice", auth, command, hops) }

    private fun enroll(line: String) = runBlocking {
        KeyEnrolment(exec).enroll("test", "127.0.0.1", server.port, "alice", password, line)
    }

    @Test
    fun `stdout, stderr and the exit status come back separately`() {
        server.passwords["alice"] = "hunter2"
        val result = run("echo out; echo err >&2; exit 3")
        assertEquals(CaptureResult("out\n", "err\n", false, false, 3, null), result)
        waitFor(message = "session left open") { server.openSessions == 0 }
    }

    @Test
    fun `huge output is capped and the command still finishes`() {
        server.passwords["alice"] = "hunter2"
        val result = run("head -c 1000000 /dev/zero | tr '\\0' a")
        assertEquals(CAPTURE_STREAM_CAP_BYTES, result.stdout.length)
        assertTrue(result.stdoutTruncated)
        assertEquals(0, result.exitStatus)
    }

    @Test(timeout = 10_000)
    fun `a hung command times out and closes the connection`() {
        server.passwords["alice"] = "hunter2"
        exec.timeoutMs = 500
        val result = run("sleep 30")
        assertEquals("Timed out after 0s", result.error)
        assertNull(result.exitStatus)
        waitFor(message = "session left open") { server.openSessions == 0 }
    }

    @Test(timeout = 10_000)
    fun `a jump host that never answers is closed by the timeout too`() {
        server.passwords["alice"] = "hunter2"
        exec.timeoutMs = 500
        val hops = listOf(ProxyHop("127.0.0.1", silent.port, "bob", AuthMethod.Password("pw")))
        val result = run("echo unreachable", hops)
        assertEquals("Timed out after 0s", result.error)
    }

    @Test
    fun `a command runs through a jump host`() {
        server.passwords["alice"] = "hunter2"
        jump.passwords["bob"] = "pw-bob"
        val hops = listOf(ProxyHop("127.0.0.1", jump.port, "bob", AuthMethod.Password("pw-bob")))
        assertEquals("hi\n", run("echo hi", hops).stdout)
        waitFor(message = "sessions left open") { server.openSessions == 0 && jump.openSessions == 0 }
    }

    @Test
    fun `a rejected login is an error, not an exit status`() {
        server.passwords["alice"] = "other"
        val result = run("true")
        assertEquals("Authentication failed - the server rejected that username or password.", result.error)
        assertNull(result.exitStatus)
    }

    @Test
    fun `enrolment creates authorized_keys with the key and is idempotent`() {
        server.passwords["alice"] = "hunter2"
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "phone").publicKeyLine
        assertTrue(enroll(key).success)
        assertTrue(enroll(key).success)
        assertEquals(listOf(key), authorizedKeys.readLines())
        assertEquals("700", permissions(authorizedKeys.parentFile!!))
        assertEquals("600", permissions(authorizedKeys))
    }

    @Test
    fun `enrolment does not glue the key onto a last line without a newline`() {
        server.passwords["alice"] = "hunter2"
        authorizedKeys.parentFile!!.mkdirs()
        authorizedKeys.writeText("ssh-ed25519 AAAAexisting old")
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "phone").publicKeyLine
        val result = enroll(key)
        assertTrue(result.message, result.success)
        assertEquals(listOf("ssh-ed25519 AAAAexisting old", key), authorizedKeys.readLines())
    }

    @Test
    fun `an enrolled key then signs in`() {
        server.passwords["alice"] = "hunter2"
        val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519, "phone")
        assertTrue(enroll(key.publicKeyLine).success)
        server.authorize(authorizedKeys.readLines().single())
        server.passwords.clear()
        val result = run("echo in", auth = AuthMethod.PrivateKey(key.privateKeyPem, null))
        assertEquals("in\n", result.stdout)
        assertFalse(result.stdoutTruncated)
    }

    private fun permissions(file: File): String =
        java.nio.file.Files.getPosixFilePermissions(file.toPath()).let { perms ->
            listOf(
                listOf("OWNER_READ", "OWNER_WRITE", "OWNER_EXECUTE"),
                listOf("GROUP_READ", "GROUP_WRITE", "GROUP_EXECUTE"),
                listOf("OTHERS_READ", "OTHERS_WRITE", "OTHERS_EXECUTE"),
            ).joinToString("") { group ->
                group.withIndex().sumOf { (i, name) ->
                    if (perms.any { it.name == name }) 4 shr i else 0
                }.toString()
            }
        }
}
