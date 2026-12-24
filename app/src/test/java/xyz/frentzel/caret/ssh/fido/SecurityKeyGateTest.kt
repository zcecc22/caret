package xyz.frentzel.caret.ssh.fido

import java.util.concurrent.CountDownLatch
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    /** Cancels an operation while its key is opening, then lets [source] finish opening it. */
    private fun cancelWhileOpening(source: suspend (opening: CountDownLatch, finish: CountDownLatch, key: Authenticator) -> Authenticator) {
        val closed = CountDownLatch(1)
        val opening = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val authenticator = object : Authenticator by SoftwareAuthenticator() {
            override fun close() = closed.countDown()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch { gate.serve { source(opening, finish, authenticator) } }
        try {
            waitFor(message = "gate never served") { gate.isServed }
            val owner = Any()
            val result = AtomicReference<Any?>()
            val signing = operation(owner, result)
            assertTrue(opening.await(5, TimeUnit.SECONDS))
            gate.cancel(owner)
            finish.countDown()
            signing.join(5_000)
            assertEquals(SecurityKeyRefusal.CANCELLED, (result.get() as SecurityKeyRefused).reason)
            assertTrue("the connection was left open", closed.await(2, TimeUnit.SECONDS))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a key that finishes opening just as its operation is cancelled is closed, and discovery stops`() {
        val stopped = CountDownLatch(1)
        cancelWhileOpening { opening, finish, key ->
            openOrClose(onFailure = { withContext(Dispatchers.Default) { stopped.countDown() } }) {
                opening.countDown()
                finish.await()
                key
            }
        }
        assertTrue("discovery was left running", stopped.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `a key handed over after the operation was cancelled is closed`() = cancelWhileOpening { opening, finish, key ->
        suspendCoroutine { continuation ->
            thread {
                opening.countDown()
                finish.await()
                continuation.resume(key)
            }
        }
    }
}
