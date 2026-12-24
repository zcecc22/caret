package xyz.frentzel.caret.core.crypto

import android.hardware.biometrics.BiometricPrompt
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps biometric prompts from stepping on each other.
 *
 * A connect with a biometric-sealed key and "confirm each signature" shows two prompts back to back:
 * the vault's "Unlock vault to connect", then SignatureGate's "Authentication Request". A prompt started
 * while the previous one is still dismissing, which is exactly what a fast tap on the first prompt
 * produces, can come back at once with [BiometricPrompt.BIOMETRIC_ERROR_CANCELED], and the signature
 * was refused as if the user had declined. (This was first seen with androidx.biometric's reused
 * fragment; the system prompt is busy for a moment after dismissing too.)
 *
 * So every prompt goes through [run], which:
 * - holds one [Mutex], so the vault and signature paths never overlap;
 * - before starting, waits until the previous prompt has reported back ([previousPromptGone]) and at
 *   least [minGapMs] has passed since it finished, capped at [settleTimeoutMs] so a prompt that
 *   never reports cannot wedge the gate;
 * - treats a [TRANSIENT_ERRORS] failure, which the app never asked for (our own cancellation never
 *   resumes the caller), as the race above: it settles again and retries once, if [mayRetry] says
 *   the screen is still there.
 */
internal class PromptSequencer(
    private val settleTimeoutMs: Long = 1_500,
    private val minGapMs: Long = 300,
    private val pollMs: Long = 50,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    private var lastFinishedAt: Long? = null

    suspend fun <T> run(
        previousPromptGone: () -> Boolean,
        mayRetry: () -> Boolean,
        attempt: suspend () -> T,
    ): T = mutex.withLock {
        settle(previousPromptGone)
        try {
            attemptOnce(attempt)
        } catch (e: BiometricAuthException) {
            if (e.errorCode !in TRANSIENT_ERRORS || !mayRetry()) throw e
            log("prompt failed with transient error ${e.errorCode} (${e.message}); settling and retrying once")
            settle(previousPromptGone)
            attemptOnce(attempt)
        }
    }

    private suspend fun <T> attemptOnce(attempt: suspend () -> T): T =
        try {
            attempt()
        } catch (e: BiometricAuthException) {
            log("prompt error ${e.errorCode}: ${e.message}")
            throw e
        } finally {
            lastFinishedAt = now()
        }

    private suspend fun settle(previousPromptGone: () -> Boolean) {
        val settled = withTimeoutOrNull(settleTimeoutMs) {
            while (true) {
                val gapOk = lastFinishedAt?.let { now() - it >= minGapMs } ?: true
                if (gapOk && previousPromptGone()) break
                delay(pollMs)
            }
        }
        if (settled == null) log("previous prompt still present after ${settleTimeoutMs}ms; starting anyway")
    }

    companion object {
        /** What a prompt started over a dismissing one fails with. Neither is a decision by the user. */
        val TRANSIENT_ERRORS = setOf(BiometricPrompt.BIOMETRIC_ERROR_CANCELED, BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE)
    }
}
