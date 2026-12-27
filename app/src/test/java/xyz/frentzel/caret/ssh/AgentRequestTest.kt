package xyz.frentzel.caret.ssh

import java.io.File
import java.security.KeyPairGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.ssh.sign.JcaSigner
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SSH_RSA
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader
import xyz.frentzel.caret.ssh.wire.SshWireWriter

/** What a hostile Host could send to have a Signature shown as something it isn't. */
class AgentRequestTest {
    @get:Rule
    val dir = TemporaryFolder()

    private fun signer(algorithm: String = "Ed25519"): SshSigner =
        KeyPairGenerator.getInstance(algorithm).generateKeyPair().let { JcaSigner(it.private, SshPublicKey.of(it.public)) }

    private val mine = signer()
    private val github = signer()
    private val evil = signer()
    private val sessionId = ByteArray(32) { it.toByte() }
    private val otherSession = ByteArray(32) { 7 }

    private fun binding(host: SshSigner, id: ByteArray, signature: ByteArray = host.sign(host.algorithms[0], id), forwarding: Boolean = false) =
        SshWireWriter().string(host.publicKey.blob).string(id).string(signature).bool(forwarding).bytes()

    private fun AgentBindings.add(contents: ByteArray) = bind(SshWireReader(contents))

    private fun login(
        id: ByteArray = sessionId,
        user: String = "git",
        key: SshPublicKey = mine.publicKey,
        hostKey: SshPublicKey? = null,
        service: String = "ssh-connection",
    ) = SshWireWriter().string(id).byte(50).string(user).string(service)
        .string(if (hostKey == null) "publickey" else "publickey-hostbound-v00@openssh.com")
        .bool(true).string(key.type).string(key.blob)
        .apply { hostKey?.let { string(it.blob) } }.bytes()

    private fun signed(purpose: String, hash: ByteArray = ByteArray(64)) =
        "SSHSIG".toByteArray() + SshWireWriter().string(purpose).string("").string("sha512").string(hash).bytes()

    private fun read(data: ByteArray, bindings: AgentBindings = AgentBindings()) = readAgentRequest(data, mine.publicKey, bindings)

    @Test
    fun `a login is bound to the Host that signed its session`() {
        val bindings = AgentBindings()
        assertTrue(bindings.add(binding(github, sessionId)))
        assertEquals(AgentRequest.Login("git", github.publicKey), read(login(), bindings))
        assertEquals(AgentRequest.Login("git", github.publicKey), read(login(hostKey = github.publicKey), bindings))
    }

    @Test
    fun `no destination is shown that the login isn't for`() {
        assertEquals("no binding", AgentRequest.Login("git", null), read(login()))
        val bindings = AgentBindings()
        assertTrue(bindings.add(binding(github, sessionId)))
        assertEquals("another session", AgentRequest.Login("git", null), read(login(id = otherSession), bindings))
        assertEquals("another Host inside", AgentRequest.Login("git", null), read(login(hostKey = evil.publicKey), bindings))
        val forwarded = AgentBindings()
        assertTrue(forwarded.add(binding(github, sessionId, forwarding = true)))
        assertEquals("a forwarding hop", AgentRequest.Login("git", null), read(login(), forwarded))
    }

    @Test
    fun `a forged, replayed or damaged binding is refused`() {
        val bindings = AgentBindings()
        val bySomeoneElse = evil.sign(evil.algorithms[0], sessionId)
        assertEquals(false, bindings.add(binding(github, sessionId, bySomeoneElse)))
        val forAnotherSession = github.sign(github.algorithms[0], otherSession)
        assertEquals(false, bindings.add(binding(github, sessionId, forAnotherSession)))
        val rsa = signer("RSA")
        assertEquals("SHA-1", false, bindings.add(binding(rsa, sessionId, rsa.sign(SSH_RSA, sessionId))))
        val good = binding(github, sessionId)
        for (cut in good.indices) assertTrue("cut at $cut", runCatching { bindings.add(good.copyOf(cut)) }.getOrDefault(false) == false)
        assertTrue(runCatching { bindings.add(good + 0) }.isFailure)
        assertEquals(AgentRequest.Login("git", null), read(login(), bindings))
    }

    @Test
    fun `a channel bound to a login can't be bound again, except to repeat itself`() {
        val bindings = AgentBindings()
        assertTrue(bindings.add(binding(evil, otherSession, forwarding = true)))
        assertTrue(bindings.add(binding(github, sessionId)))
        assertEquals(false, bindings.add(binding(evil, ByteArray(32) { 9 })))
        assertEquals(AgentRequest.Login("git", github.publicKey), read(login(), bindings))
        val same = AgentBindings()
        assertTrue(same.add(binding(evil, sessionId, forwarding = true)))
        assertEquals("the same session, another Host", false, same.add(binding(github, sessionId)))
    }

    @Test
    fun `the number of bindings is limited`() {
        val bindings = AgentBindings()
        val accepted = (0 until 40).count { bindings.add(binding(github, ByteArray(32) { i -> (i + it).toByte() }, forwarding = true)) }
        assertEquals(16, accepted)
    }

    @Test
    fun `signed data names its purpose`() {
        assertEquals(AgentRequest.Signed("git", SignedDigest("SHA-512", "00".repeat(64))), read(signed("git", ByteArray(64))))
        assertEquals("file", (read(signed("file")) as AgentRequest.Signed).purpose)
    }

    @Test
    fun `anything else is unidentified`() {
        val requests = mapOf(
            "text" to "hello".toByteArray(),
            "nothing" to ByteArray(0),
            "a login with another Key" to login(key = evil.publicKey),
            "another service" to login(service = "ssh-userauth"),
            "a login with more after it" to login() + 1,
            "a login cut short" to login().dropLast(1).toByteArray(),
            "signed data with more after it" to signed("git") + 1,
            "a hash of the wrong length" to signed("git", ByteArray(20)),
            "no purpose" to signed(""),
        )
        requests.forEach { (name, data) -> assertEquals(name, AgentRequest.Unidentified, read(data)) }
    }

    @Test
    fun `text that could imitate the rest of the prompt is not shown`() {
        val hostile = listOf(
            "git to github.com as you", "git\nApproved", "git\u202Emoc.buhtig", "g\u0456t", "x".repeat(65), "",
        )
        hostile.forEach { assertEquals(it, AgentRequest.Unidentified, read(login(user = it))) }
        listOf("git\" with nothing", "a\nb", "\u202Etig", "x".repeat(65))
            .forEach { assertEquals(it, AgentRequest.Unidentified, read(signed(it))) }
    }

    private val push = listOf(RemoteCommand("git push", "ssh git@github.com"))

    private fun asked(request: AgentRequest, name: String? = null, found: List<RemoteCommand> = push) =
        describe(request, "nas", "laptop", found) { name }.prompt

    @Test
    fun `the prompt asks a question, says who asks, and keeps what the Host only says for last`() {
        val login = AgentRequest.Login("git", github.publicKey)
        assertEquals(
            SignPrompt(
                "Sign In to github.com?", "Requested by nas",
                """
                Username: git
                Key: laptop

                Command, as reported by nas:
                git push
                """.trimIndent(),
            ),
            asked(login, "github.com"),
        )
        assertEquals("Username: git\nKey: laptop\n\nCommand: unknown", asked(login, "github.com", emptyList()).description)
        assertEquals("Sign Git data?", asked(AgentRequest.Signed("git")).title)
        assertEquals("Sign data for \"file\"?", asked(AgentRequest.Signed("file")).title)
        val commit = GitContent("Git Commit", listOf("Message: fix: a thing", "Author: Ann"))
        val signing = describe(AgentRequest.Signed("git"), "nas", "laptop", push, commit) { null }.prompt
        assertEquals("Sign a Git Commit?", signing.title)
        assertEquals("Message: fix: a thing\nAuthor: Ann\nKey: laptop", signing.description!!.substringBefore("\n\n"))
    }

    @Test
    fun `a proven Host without a name is shown by its Host Key`() {
        val unknown = asked(AgentRequest.Login("git", github.publicKey))
        assertEquals("Sign In to an unknown Host?", unknown.title)
        assertTrue("Host Key: ${github.publicKey.sha256Fingerprint}" in unknown.description!!.lines())
    }

    @Test
    fun `an unproven or unidentified request says so first, and shows the process too`() {
        val unproven = asked(AgentRequest.Login("git", null))
        assertEquals("Sign In to an unproven Host?", unproven.title)
        assertEquals("nas did not prove where this login goes.", unproven.description!!.lines().first())
        assertFalse("Host Key" in unproven.description)
        assertEquals(listOf("git push", "ssh git@github.com"), unproven.description.lines().takeLast(2))
        val unidentified = asked(AgentRequest.Unidentified)
        assertEquals("Sign unidentified data?", unidentified.title)
        assertEquals("Caret cannot identify the data. Approve only if you expect this request.", unidentified.description!!.lines().first())
    }

    @Test
    fun `a Host is named as the user trusted it, a published one by its own name, a revoked one not at all`() {
        val file = File(dir.root, "known_hosts")
        val published = SshPublicKey.fromLine("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl")!!
        assertEquals("github.com", hostNameOf(file, published))
        assertNull(hostNameOf(file, github.publicKey))
        file.writeText("[box]:2222 ${github.publicKey.line()}\n@cert-authority *.lan ${evil.publicKey.line()}\n")
        assertEquals("[box]:2222", hostNameOf(file, github.publicKey))
        assertNull("a CA is not a Host", hostNameOf(file, evil.publicKey))
        file.appendText("@revoked * ${github.publicKey.line()}\n@revoked * ${published.line()}\n")
        assertNull(hostNameOf(file, github.publicKey))
        assertNull(hostNameOf(file, published))
    }
}
