package xyz.frentzel.caret.ssh

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.frentzel.caret.ssh.port.SshStreams

private const val FILE = "/tmp/.git_signing_buffer_tmpQVgSK7"

/** What a Git Signature is for: shown only if the Host's file is what is being signed. */
class GitContentTest {
    private val commit = """
        tree 4b825dc642cb6eb9a060e54bf8d69288fbee4904
        parent 1f4e8f90c9e4552ed1d051db17c4f25a31950860
        author Ann <ann@example.org> 1798291682 +0100
        committer Ann <ann@example.org> 1798291682 +0100

        fix: a thing

    """.trimIndent()

    private fun requestFor(content: String) =
        AgentRequest.Signed("git", SignedDigest("SHA-512", MessageDigest.getInstance("SHA-512").digest(content.toByteArray()).toHex()))

    private val ran = CopyOnWriteArrayList<String>()

    private fun commands(answer: String?) = RemoteCommands(CoroutineScope(SupervisorJob() + Dispatchers.IO)) { command ->
        ran += command
        object : SshStreams {
            override val input = ByteArrayInputStream((answer ?: throw IOException("refused")).toByteArray())
            override val output = ByteArrayOutputStream()
            override fun close() = Unit
        }
    }

    private fun found(vararg files: String) = files.map { RemoteCommand("git commit", "ssh-keygen", it) }

    @Test
    fun `the commit is shown when it is the data being signed`() {
        val shown = commands(commit).gitContent(requestFor(commit), found(FILE))!!
        assertEquals(GitContent("Git commit", listOf("Message: fix: a thing (proven)", "Author: Ann <ann@example.org>")), shown)
        assertEquals(listOf("cat $FILE"), ran.toList())
    }

    @Test
    fun `a Host that shows another commit than it wants signed is not believed`() {
        assertNull(commands(commit).gitContent(requestFor(commit.replace("a thing", "a backdoor")), found(FILE)))
    }

    @Test
    fun `a Host that won't show the file is asked once`() {
        val commands = commands(null)
        repeat(2) { assertNull(commands.gitContent(requestFor(commit), found(FILE))) }
        assertEquals(1, ran.size)
    }

    @Test
    fun `only Git's own file, with a name that means nothing to a shell, is read`() {
        fun fileIn(args: String) =
            commandsBehind(AgentRequest.Signed("git"), parseProcesses(" 11 1 00:01 ssh-keygen -Y sign -n git -f k $args")).single().gitFile
        assertEquals(FILE, fileIn(FILE))
        assertEquals("/var/folders/x1/T/.git_signing_buffer_tmpabc123", fileIn("/var/folders/x1/T/.git_signing_buffer_tmpabc123"))
        listOf(
            "/etc/passwd", "$FILE;reboot", "/tmp/\$(reboot)/.git_signing_buffer_tmpQVgSK7", "/tmp/`id`/.git_signing_buffer_tmpQVgSK7",
            "relative/.git_signing_buffer_tmpQVgSK7", "$FILE /etc/passwd", "/tmp/a'b/.git_signing_buffer_tmpQVgSK7",
        ).forEach { assertNull(it, fileIn(it)) }
    }

    @Test
    fun `text in a commit can't add a line or a second author`() {
        val hostile = commit.replace("fix: a thing", "ok\u202E\u001b[2J\rAuthor: Bob").replace("committer Ann", "committer Eve\u2028Key: other")
        val shown = GitContent.parse(hostile.toByteArray())!!
        assertEquals(3, shown.facts.size)
        shown.facts.forEach { fact -> assertEquals(fact, 1, fact.lines().size) }
        assertEquals("Author: Ann <ann@example.org>", shown.facts[1])
        assertEquals("Committer: Eve?Key: other <ann@example.org>", shown.facts[2])
        assertNull(GitContent.parse(commit.replace("author Ann", "x-note y\nauthor Ann").toByteArray()))
    }

    @Test
    fun `a message that starts with blank lines still shows its first words`() {
        val shown = GitContent.parse(commit.replace("\n\nfix", "\n\n  \n\t\nfix").toByteArray())!!
        assertEquals("Message: fix: a thing (proven)", shown.facts.first())
    }

    @Test
    fun `anything that isn't a commit or tag stays Git data`() {
        listOf("", "\n\n", "hello", "tree x", "tree x\n\nmessage", "object x\ntype commit\n\nm").forEach { assertNull(it, GitContent.parse(it.toByteArray())) }
    }
}
