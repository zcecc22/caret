package xyz.frentzel.caret.core.crypto

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import java.security.Signature
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * A [BiometricPrompt] auth failed, was cancelled, or errored. [errorCode] is one of the platform's
 * `BiometricPrompt.BIOMETRIC_ERROR_*` codes, or [ERROR_NEGATIVE_BUTTON].
 */
class BiometricAuthException(val errorCode: Int, message: String) : Exception(message)

/**
 * The prompt's own Cancel button. The platform reports it through the button's listener, not as an
 * error code, so it gets one here; 13 is the value androidx.biometric used for it.
 */
const val ERROR_NEGATIVE_BUTTON = 13

/**
 * True when [this] is the user backing out of a biometric prompt (the negative button, a back
 * gesture, or the system cancelling the prompt on their behalf) rather than a genuine failure
 * (lockout, no biometric enrolled, a vanished Keystore key, etc.). Callers of resolve use this to
 * abort quietly on cancellation while still surfacing every other failure.
 */
fun Exception.isBiometricCancellation(): Boolean =
    this is BiometricAuthException &&
            (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED ||
                    errorCode == ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED)

/** False only on a phone with nothing to ask for: a sensor locked or busy for the moment still counts. */
fun Context.hasBiometric(): Boolean =
    getSystemService(BiometricManager::class.java).canAuthenticate(BIOMETRIC_STRONG) !in
        setOf(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE)

/**
 * A `BIOMETRIC_STRONG` [BiometricPrompt] round trip with no `CryptoObject`: the only form that works
 * for VaultCrypto.ALIAS_BIOMETRIC_WINDOWED. A time-bound key cannot be initialised at all before the
 * user authenticates - `Cipher.init` itself throws - so there is no cipher to wrap. The caller
 * prompts with this, then retries the whole Keystore operation inside the window the prompt opened.
 *
 * The exception is a Secure Hardware Key that needs a fingerprint for every Signature: it isn't
 * time-bound, so the begun Signature exists before the prompt, which unlocks that one alone.
 */
class BiometricGate {

    private val sequencer = PromptSequencer(log = { Log.w(TAG, it) })

    // The platform prompt is drawn by the system, not by a fragment of ours, so "the previous prompt
    // is gone" is "its callback has arrived". Main thread only.
    private var showing = false

    /**
     * Returns normally once the user has authenticated, which is all the caller needs: the window is
     * now open for every key on this device requiring `BIOMETRIC_STRONG`, so the operation that just
     * failed can simply be retried. Throws [BiometricAuthException] on cancellation or failure.
     *
     * Every prompt in the app comes through here, on the main thread, one at a time; see
     * [PromptSequencer] for why a prompt waits for the previous one to finish dismissing.
     */
    suspend fun authenticate(
        activity: ComponentActivity,
        title: String,
        subtitle: String? = null,
        description: String? = null,
        unlocks: Signature? = null,
    ): Unit =
        withContext(Dispatchers.Main.immediate) {
            sequencer.run(
                previousPromptGone = { !showing },
                mayRetry = {
                    !activity.isFinishing && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                },
            ) {
                prompt(activity, title = title, subtitle = subtitle, description = description, unlocks = unlocks)
            }
        }

    private suspend fun prompt(
        activity: ComponentActivity,
        title: String,
        subtitle: String?,
        description: String?,
        unlocks: Signature?,
    ): Unit =
        suspendCancellableCoroutine { cont ->
            val executor = activity.mainExecutor
            fun finish(error: BiometricAuthException?) {
                showing = false
                if (!cont.isActive) return
                if (error == null) cont.resume(Unit) else cont.resumeWithException(error)
            }
            val prompt =
                BiometricPrompt.Builder(activity)
                    .setTitle(title)
                    .apply { if (subtitle != null) setSubtitle(subtitle) }
                    .apply { if (description != null) setDescription(description) }
                    .setNegativeButton("Cancel", executor) { _, _ ->
                        finish(BiometricAuthException(ERROR_NEGATIVE_BUTTON, "Cancel"))
                    }
                    .setAllowedAuthenticators(BIOMETRIC_STRONG)
                    .build()
            val callback =
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        finish(null)
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        finish(BiometricAuthException(errorCode, errString.toString()))
                    }

                    override fun onAuthenticationFailed() {
                        // A single failed match (bad fingerprint/face): prompt stays open for retry.
                    }
                }
            val cancel = CancellationSignal()
            cont.invokeOnCancellation { cancel.cancel() }
            showing = true
            if (unlocks == null) {
                prompt.authenticate(cancel, executor, callback)
            } else {
                prompt.authenticate(BiometricPrompt.CryptoObject(unlocks), cancel, executor, callback)
            }
        }

    private companion object {
        const val TAG = "BiometricGate"
    }
}
