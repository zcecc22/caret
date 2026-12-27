package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which command a Host's process list says is waiting for a Signature. */
class RemoteCommandTest {
    private val login = AgentRequest.Login("git", null)
    private val git = AgentRequest.Signed("git")

    private fun found(request: AgentRequest, vararg lines: String) =
        commandsBehind(request, parseProcesses(lines.joinToString("\n"))).map { it.command to it.process }

    private val session = arrayOf(
        "  900     1  3-04:05:06 sshd-session: alice@pts/0",
        "  901   900  3-04:05:06 -bash",
        "  902   901    12:25:17 tmux new -As0",
        "  910     1    12:25:17 tmux: server",
        "  911   910    12:25:17 -zsh",
        "  950   911    02:00:00 ssh oldbox",
    )

    @Test
    fun `git push, also in tmux and past an older Session`() {
        assertEquals(
            listOf("git push github main" to "/usr/bin/ssh git@github.com git-receive-pack 'zcecc22/caret.git'"),
            found(
                login, *session,
                " 1000   911       00:01 git push github main",
                " 1001  1000       00:01 /usr/bin/ssh git@github.com git-receive-pack 'zcecc22/caret.git'",
            ),
        )
    }

    @Test
    fun `git pull is what was typed, not the fetch it runs, nor the shell in between`() {
        assertEquals(
            listOf("git pull" to "ssh -o X=1 git@github.com git-upload-pack 'a.git'"),
            found(
                login, *session,
                " 1000   911       00:01 git pull",
                " 1001  1000       00:01 /usr/lib/git-core/git fetch --update-head-ok",
                " 1002  1001       00:01 /bin/sh -c ssh -o X=1 \"$@\" ssh -o X=1 git@github.com",
                " 1003  1002       00:00 ssh -o X=1 git@github.com git-upload-pack 'a.git'",
            ),
        )
    }

    @Test
    fun `git commit runs ssh-keygen, which no login does`() {
        val lines = arrayOf(
            *session,
            " 1000   911       00:01 git commit -S -m fix: a thing",
            " 1001  1000       00:00 ssh-keygen -Y sign -n git -f /home/alice/.ssh/id.pub /tmp/buffer",
        )
        assertEquals(listOf("git commit -S -m fix: a thing"), found(git, *lines).map { it.first })
        assertEquals(emptyList<Any>(), found(login, *lines))
    }

    @Test
    fun `scp and a script are commands, a plain shell is not`() {
        assertEquals(
            listOf("scp a.txt box:"),
            found(login, " 10  9 00:01 scp a.txt box:", " 11 10 00:01 /usr/bin/ssh -x box sftp").map { it.first },
        )
        assertEquals(
            listOf("bash ./deploy.sh prod" to "ssh box"),
            found(login, " 10  9 00:09 bash ./deploy.sh prod", " 11 10 00:01 ssh box"),
        )
        for (parent in listOf("-bash", "bash", "/bin/sh -c ssh box", "bash --login", "sshd: alice@notty", "tmux: server")) {
            assertEquals(parent, listOf(null to "ssh box"), found(login, " 10  9 00:09 $parent", " 11 10 00:01 ssh box"))
        }
        assertEquals("no parent", listOf(null to "ssh box"), found(login, " 11 10 00:01 ssh box"))
    }

    @Test
    fun `a shared background connection and an old Session are never named`() {
        assertEquals(
            emptyList<Any>(),
            found(login, " 11 1 00:01 ssh: /home/alice/.ssh/cm-github [mux]", " 12 1 02:01 ssh box", " 13 1 1-00:00:00 ssh box"),
        )
    }

    @Test
    fun `requests at the same time are all named`() {
        val all = found(login, " 11 1 00:01 ssh a", " 12 1 00:03 ssh b", " 13 1 00:04 ssh c", " 14 1 00:05 ssh d", " 15 1 00:30 ssh e")
        assertEquals(listOf("ssh a", "ssh b", "ssh c", "ssh d"), all.map { it.second })
        assertEquals(
            listOf("Command, one of 4 reported by nas:", "- ssh a", "- ssh b", "- ssh c"),
            commandLines(all.map { RemoteCommand(it.first, it.second) }, "nas"),
        )
    }

    @Test
    fun `a listing that makes no sense names nothing`() {
        for (listing in listOf("", "ps: unrecognized option", "\n\n", "Welcome!\n1 2 3 ssh box", "99999999999 1 00:01 ssh box", " 11 1 00:01")) {
            assertEquals(listing, emptyList<Any>(), found(login, listing))
        }
        // Processes that are each other's parent.
        assertEquals(1, found(login, " 1 2 00:01 git a", " 2 1 00:01 git b", " 3 1 00:01 ssh box").size)
        assertEquals(1, found(login, " 3 3 00:01 ssh box").size)
        assertEquals("a startup file's greeting", 1, found(login, "Welcome!", " 11 1 00:01 ssh box\r").size)
    }

    @Test
    fun `hostile text stays on its line, visible and in order`() {
        val hostile = "ssh a\u001b[2J\u2028Host Key:\tgood\u202Ebad\u200B\u05D0\u0301  end\uD800"
        assertEquals("ssh a?[2J?Host Key:?good?bad???  end?".replace("  ", " "), shownText(hostile))
        assertEquals("git commit -m café 日本 🎉", shownText("git commit -m café 日本 🎉"))
        val long = shownText("ssh " + "x".repeat(5_000) + " the-end")
        assertTrue(long.length <= 300)
        assertTrue(long.startsWith("ssh xxx") && long.endsWith("the-end") && " … " in long)
        val emoji = shownText("🎉".repeat(400) + "a")
        assertFalse(emoji.replace("🎉", "").any { it.isSurrogate() })
    }

    @Test
    fun `the prompt's lines`() {
        assertEquals(listOf("Command: unknown"), commandLines(emptyList(), "nas"))
        val reported = "Command, as reported by nas:"
        val push = listOf(RemoteCommand("git push", "ssh box"))
        assertEquals(listOf(reported, "git push"), commandLines(push, "nas"))
        assertEquals(listOf(reported, "git push", "ssh box"), commandLines(push, "nas", withProcess = true))
        assertEquals(listOf(reported, "ssh box"), commandLines(listOf(RemoteCommand(null, "ssh box")), "nas", withProcess = true))
    }
}
