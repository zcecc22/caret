package xyz.frentzel.caret.ssh.fido

import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import xyz.frentzel.caret.testing.waitFor

class SecurityKeyGateTest {
    private val gate = SecurityKeyGate()

    private fun operation(owner: Any, result: AtomicReference<Any?>) = thread {
        result.set(runCatching { gate.withAuthenticator(owner, "Key", block = { _, _ -> "signed" }) }.fold({ it }, { it }))
    }

    @Test
    fun `cancelling an operation that waits its turn ends it, and leaves the one on screen alone`() {
        SecurityKeyScreen(gate, authenticator = null).use { screen ->
            val shown = Any()
            val waiting = Any()
            val first = AtomicReference<Any?>()
            val second = AtomicReference<Any?>()
            val a = operation(shown, first)
            waitFor(message = "the first never looked for a key") { screen.connectLabels.isNotEmpty() }
            val b = operation(waiting, second)
            waitFor(message = "the second never queued") { b.state == Thread.State.WAITING }

            gate.cancel(waiting)
            b.join(2_000)
            assertFalse("still waiting behind the first", b.isAlive)
            assertEquals(SecurityKeyRefusal.CANCELLED, (second.get() as SecurityKeyRefused).reason)
            assertEquals(null, first.get())

            gate.cancel(shown)
            a.join(2_000)
            assertEquals(SecurityKeyRefusal.CANCELLED, (first.get() as SecurityKeyRefused).reason)
        }
    }

    @Test
    fun `an operation waiting its turn runs once the first is done`() {
        val authenticator = SoftwareAuthenticator()
        SecurityKeyScreen(gate, authenticator).use {
            val results = List(3) { AtomicReference<Any?>() }
            results.map { operation(Any(), it) }.forEach { it.join(5_000) }
            assertEquals(listOf("signed", "signed", "signed"), results.map { it.get() })
        }
    }
}
