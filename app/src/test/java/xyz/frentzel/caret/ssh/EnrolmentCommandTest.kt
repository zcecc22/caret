package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs the real enrolment command through `/bin/sh` against a throwaway HOME, so the shell logic is
 * tested as a shell would run it, not as a string.
 */
class EnrolmentCommandTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val newKey = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAINEW caret"

    private fun run(existing: String?): Pair<String, String> {
        assumeTrue(File("/bin/sh").canExecute())
        val home = tmp.newFolder()
        val keys = File(home, ".ssh/authorized_keys")
        if (existing != null) {
            keys.parentFile!!.mkdirs()
            keys.writeText(existing)
        }
        val process = ProcessBuilder("/bin/sh", "-c", enrolmentCommand(newKey))
            .apply { environment()["HOME"] = home.path }
            .redirectErrorStream(true)
            .start()
        process.waitFor(10, TimeUnit.SECONDS)
        return process.inputStream.bufferedReader().readText().trim() to keys.readText()
    }

    @Test
    fun `no file yet gets one line`() {
        assertEquals(ENROLMENT_OK_MARKER to "$newKey\n", run(existing = null))
    }

    @Test
    fun `an empty file gets one line with no blank line before it`() {
        assertEquals(ENROLMENT_OK_MARKER to "$newKey\n", run(existing = ""))
    }

    @Test
    fun `a last line without a newline is terminated, not joined`() {
        val old = "ssh-ed25519 AAAAOLD old@host"
        assertEquals(ENROLMENT_OK_MARKER to "$old\n$newKey\n", run(existing = old))
    }

    @Test
    fun `a properly terminated file is appended to as is`() {
        val old = "ssh-ed25519 AAAAOLD old@host\n"
        assertEquals(ENROLMENT_OK_MARKER to "$old$newKey\n", run(existing = old))
    }

    @Test
    fun `a key already present is not added twice`() {
        val existing = "ssh-rsa AAAAOTHER x\n$newKey\n"
        assertEquals(ENROLMENT_OK_MARKER to existing, run(existing = existing))
    }
}
