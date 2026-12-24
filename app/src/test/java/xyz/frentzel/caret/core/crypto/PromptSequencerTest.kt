package xyz.frentzel.caret.core.crypto

import android.hardware.biometrics.BiometricPrompt
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The back-to-back biometric prompt race: a prompt started while the previous one's fragment is
 * still dismissing fails with ERROR_CANCELED. Real time with short timeouts, since this project has
 * no kotlinx-coroutines-test.
 */
class PromptSequencerTest {

    private fun sequencer(settleTimeoutMs: Long = 500, minGapMs: Long = 0) =
        PromptSequencer(settleTimeoutMs = settleTimeoutMs, minGapMs = minGapMs, pollMs = 5)

    private fun cancelled() = BiometricAuthException(BiometricPrompt.BIOMETRIC_ERROR_CANCELED, "Cancelled")

    @Test
    fun `waits for the previous prompt to be gone before prompting`() = runBlocking {
        val polls = AtomicInteger()
        var promptedAfterPolls = -1
        sequencer().run(previousPromptGone = { polls.incrementAndGet() > 3 }, mayRetry = { true }) {
            promptedAfterPolls = polls.get()
        }
        assertTrue("prompted before the fragment was gone", promptedAfterPolls > 3)
    }

    @Test
    fun `a stuck fragment cannot wedge the gate`() = runBlocking {
        var prompted = false
        sequencer(settleTimeoutMs = 50).run(previousPromptGone = { false }, mayRetry = { true }) {
            prompted = true
        }
        assertTrue(prompted)
    }

    @Test
    fun `a spurious cancel is retried once and the retry can succeed`() = runBlocking {
        val attempts = AtomicInteger()
        val result = sequencer().run(previousPromptGone = { true }, mayRetry = { true }) {
            if (attempts.incrementAndGet() == 1) throw cancelled()
            "approved"
        }
        assertEquals("approved", result)
        assertEquals(2, attempts.get())
    }

    @Test
    fun `hardware-unavailable is treated as transient too`() = runBlocking {
        val attempts = AtomicInteger()
        sequencer().run(previousPromptGone = { true }, mayRetry = { true }) {
            if (attempts.incrementAndGet() == 1) {
                throw BiometricAuthException(BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE, "Busy")
            }
        }
        assertEquals(2, attempts.get())
    }

    @Test
    fun `only one retry`() = runBlocking {
        val attempts = AtomicInteger()
        try {
            sequencer().run(previousPromptGone = { true }, mayRetry = { true }) {
                attempts.incrementAndGet()
                throw cancelled()
            }
            fail("expected the second cancel to propagate")
        } catch (e: BiometricAuthException) {
            assertEquals(BiometricPrompt.BIOMETRIC_ERROR_CANCELED, e.errorCode)
        }
        assertEquals(2, attempts.get())
    }

    @Test
    fun `a user decision is never retried`() = runBlocking {
        for (code in listOf(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED, ERROR_NEGATIVE_BUTTON, BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT)) {
            val attempts = AtomicInteger()
            try {
                sequencer().run(previousPromptGone = { true }, mayRetry = { true }) {
                    attempts.incrementAndGet()
                    throw BiometricAuthException(code, "no")
                }
                fail("expected error $code to propagate")
            } catch (e: BiometricAuthException) {
                assertEquals(code, e.errorCode)
            }
            assertEquals("error $code was retried", 1, attempts.get())
        }
    }

    @Test
    fun `no retry once the screen is gone`() = runBlocking {
        val attempts = AtomicInteger()
        try {
            sequencer().run(previousPromptGone = { true }, mayRetry = { false }) {
                attempts.incrementAndGet()
                throw cancelled()
            }
            fail("expected the cancel to propagate")
        } catch (_: BiometricAuthException) {
        }
        assertEquals(1, attempts.get())
    }

    @Test
    fun `concurrent prompts never overlap`() = runBlocking {
        val seq = sequencer()
        val inFlight = AtomicInteger()
        var overlapped = false
        (1..3).map {
            async {
                seq.run(previousPromptGone = { true }, mayRetry = { true }) {
                    if (inFlight.incrementAndGet() > 1) overlapped = true
                    delay(20)
                    inFlight.decrementAndGet()
                }
            }
        }.awaitAll()
        assertFalse("two prompts were on screen at once", overlapped)
    }

    @Test
    fun `the next prompt waits out the minimum gap after the previous one`() = runBlocking {
        val seq = sequencer(minGapMs = 120)
        seq.run(previousPromptGone = { true }, mayRetry = { true }) { }
        val firstEnded = System.nanoTime()
        var secondStarted = 0L
        seq.run(previousPromptGone = { true }, mayRetry = { true }) { secondStarted = System.nanoTime() }
        val gapMs = (secondStarted - firstEnded) / 1_000_000
        assertTrue("second prompt started after only ${gapMs}ms", gapMs >= 100)
    }
}
