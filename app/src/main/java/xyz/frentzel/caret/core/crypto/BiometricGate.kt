package xyz.frentzel.caret.core.crypto

import android.util.Log
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** A [BiometricPrompt] auth failed, was cancelled, or errored - see BiometricPrompt.AuthenticationCallback.onAuthenticationError. */
class BiometricAuthException(val errorCode: Int, message: String) : Exception(message)

/**
 * True when [this] is the user backing out of a biometric prompt (the negative button, a back
 * gesture, or the system cancelling the prompt on their behalf) rather than a genuine failure
 * (lockout, no biometric enrolled, a vanished Keystore key, etc.). Callers of resolve use this to
 * abort quietly on cancellation while still surfacing every other failure.
 */
fun Exception.isBiometricCancellation(): Boolean =
    this is BiometricAuthException &&
            (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED)

/**
 * A `BIOMETRIC_STRONG` [BiometricPrompt] round trip with no `CryptoObject`: the only form that works
 * for VaultCrypto.ALIAS_BIOMETRIC_WINDOWED. A time-bound key cannot be initialised at all before the
 * user authenticates - `Cipher.init` itself throws - so there is no cipher to wrap. The caller
 * prompts with this, then retries the whole Keystore operation inside the window the prompt opened.
 */
@Singleton
class BiometricGate @Inject constructor() {

    private val sequencer = PromptSequencer(log = { Log.w(TAG, it) })

    /**
     * Returns normally once the user has authenticated, which is all the caller needs: the window is
     * now open for every key on this device requiring `BIOMETRIC_STRONG`, so the operation that just
     * failed can simply be retried. Throws [BiometricAuthException] on cancellation or failure.
     *
     * Every prompt in the app comes through here, on the main thread, one at a time; see
     * [PromptSequencer] for why a prompt waits for the previous one to finish dismissing.
     */
    suspend fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String? = null,
        description: String? = null,
        negativeLabel: String = "Cancel",
    ): Unit =
        withContext(Dispatchers.Main.immediate) {
            sequencer.run(
                previousPromptGone = {
                    activity.supportFragmentManager.findFragmentByTag(BIOMETRIC_FRAGMENT_TAG) == null
                },
                mayRetry = {
                    !activity.isFinishing && activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                },
            ) {
                prompt(activity, title = title, subtitle = subtitle, description = description, negativeLabel = negativeLabel)
            }
        }

    private suspend fun prompt(
        activity: FragmentActivity,
        title: String,
        subtitle: String?,
        description: String?,
        negativeLabel: String,
    ): Unit =
        suspendCancellableCoroutine { cont ->
            val executor = ContextCompat.getMainExecutor(activity)
            val prompt =
                BiometricPrompt(
                    activity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onAuthenticationError(
                            errorCode: Int,
                            errString: CharSequence
                        ) {
                            if (cont.isActive) cont.resumeWithException(
                                BiometricAuthException(
                                    errorCode,
                                    errString.toString()
                                )
                            )
                        }

                        override fun onAuthenticationFailed() {
                            // A single failed match (bad fingerprint/face): prompt stays open for
                            // retry.
                        }
                    },
                )
            val info =
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(title)
                    .apply { if (subtitle != null) setSubtitle(subtitle) }
                    .apply { if (description != null) setDescription(description) }
                    .setNegativeButtonText(negativeLabel)
                    .setAllowedAuthenticators(BIOMETRIC_STRONG)
                    .build()
            cont.invokeOnCancellation { prompt.cancelAuthentication() }
            prompt.authenticate(info)
        }

    private companion object {
        const val TAG = "BiometricGate"

        /** The tag androidx.biometric adds its headless fragment under (BiometricPrompt.BIOMETRIC_FRAGMENT_TAG, private). */
        const val BIOMETRIC_FRAGMENT_TAG = "androidx.biometric.BiometricFragment"
    }
}
