package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.testing.waitFor
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** A question raised after its attempt ended has nobody left to take it off the screen. */
class EndedAttemptPromptTest {
    @Test
    fun `closing a session at the first login question doesn't raise the second`() {
        val gate = KeyboardInteractiveGate()
        val prompter = gate.newPrompter()
        gate.label(prompter, "alice@host:22")
        val answers = CompletableFuture.supplyAsync {
            listOf("Password: ", "Code: ").map { prompter.respond("", "", it, false) }
        }
        waitFor(message = "no question") { gate.pending.value.isNotEmpty() }

        gate.cancel(prompter)

        assertEquals(listOf("", ""), answers.get(5, TimeUnit.SECONDS))
        assertTrue(gate.pending.value.isEmpty())
    }

    @Test
    fun `the next attempt may ask again`() {
        val gate = KeyboardInteractiveGate()
        val prompter = gate.newPrompter()
        gate.cancel(prompter)
        gate.label(prompter, "alice@host:22")
        val answer = CompletableFuture.supplyAsync { prompter.respond("", "", "Code: ", false) }
        waitFor(message = "no question") { gate.pending.value.isNotEmpty() }
        gate.pending.value.values.single().respond("123")
        assertEquals("123", answer.get(5, TimeUnit.SECONDS))
    }

    @Test
    fun `a Host Key arriving after its attempt ended is refused without asking`() {
        val gate = HostVerificationGate()
        val attempt = Any()
        gate.cancel(attempt)
        val decision = CompletableFuture.supplyAsync {
            gate.requestDecision(attempt, 1, "s", "host", "ssh-ed25519", "SHA256:x", isMismatch = false)
        }
        assertFalse(decision.get(5, TimeUnit.SECONDS))
        assertTrue(gate.pending.value.isEmpty())
    }
}
