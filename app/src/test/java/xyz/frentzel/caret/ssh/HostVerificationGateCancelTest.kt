package xyz.frentzel.caret.ssh

import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostVerificationGateCancelTest {
    private fun ask(gate: HostVerificationGate, token: Any, sessionId: Long): CompletableFuture<Boolean> =
        CompletableFuture.supplyAsync {
            gate.requestDecision(token, sessionId, "s$sessionId", "host", "ssh-ed25519", "SHA256:x", isMismatch = false)
        }

    private fun awaitPending(gate: HostVerificationGate, count: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (gate.pending.value.size < count) {
            check(System.nanoTime() < deadline) { "requests never became pending" }
            Thread.sleep(5)
        }
    }

    @Test
    fun `closing a session rejects its pending host key and leaves other sessions alone`() {
        val gate = HostVerificationGate()
        val closed = ask(gate, Any(), sessionId = 7)
        val other = ask(gate, Any(), sessionId = 8)
        awaitPending(gate, 2)

        gate.cancelSession(7)

        assertFalse(closed.get(5, TimeUnit.SECONDS))
        assertEquals(listOf(8L), gate.pending.value.values.map { it.sessionId })
        assertFalse(other.isDone)

        gate.pending.value.values.single().decide(true)
        assertTrue(other.get(5, TimeUnit.SECONDS))
    }
}
