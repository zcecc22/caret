package xyz.frentzel.caret.ssh

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import xyz.frentzel.caret.ssh.port.Prompter

/**
 * [sessionLabel] tells the user which server they are answering. Several sessions can authenticate
 * at once while only one prompt is shown at a time.
 */
data class KeyboardInteractivePrompt(
    val sessionLabel: String,
    val name: String,
    val instruction: String,
    val prompt: String,
    val echo: Boolean,
    val respond: (String) -> Unit,
)

/**
 * The same blocking bridge as [HostVerificationGate], for the keyboard-interactive 2FA dialog. Two
 * three-line classes beat the abstraction that would unify them.
 *
 * Keyed per prompter for the same reason: [newPrompter] hands out one per attempt, and two sessions
 * mid-prompt would otherwise clobber each other's single pending slot and leave an auth thread
 * blocked forever.
 *
 * [cancel] has `HostVerificationGate.cancel`'s shape but not its reach. [requestResponse]'s
 * `runBlocking` sits in the same coroutine suspended inside [SshConnection.connect], so
 * [SessionManager.attemptConnect]'s `finally` cannot run while a prompt it raised is pending; by
 * the time it does, the prompt is resolved and its [cancel] is cleanup. The rescue is
 * SessionManager.closeSession calling [cancel] from outside the blocked coroutine, the only way to
 * release a stuck auth thread when a session is closed mid-prompt.
 */
class KeyboardInteractiveGate {
    private val _pending = MutableStateFlow<Map<Any, KeyboardInteractivePrompt>>(emptyMap())
    val pending: StateFlow<Map<Any, KeyboardInteractivePrompt>> = _pending

    private val inFlight = ConcurrentHashMap<Any, CompletableDeferred<String>>()

    // No session exists yet when newPrompter() is called, so the label is attached separately.
    private val labels = ConcurrentHashMap<Any, String>()

    /**
     * Called at the start of every attempt on that prompter, reconnects included. resolve runs before
     * [SessionManager.openSession] assigns a session, so [newPrompter] has nothing to attach yet.
     */
    fun label(token: Any, sessionLabel: String) {
        labels[token] = sessionLabel
    }

    private fun requestResponse(
        token: Any,
        name: String,
        instruction: String,
        prompt: String,
        echo: Boolean
    ): String =
        runBlocking {
            val deferred = CompletableDeferred<String>()
            inFlight[token] = deferred
            val sessionLabel = labels[token] ?: ""
            _pending.update {
                it + (token to KeyboardInteractivePrompt(
                    sessionLabel,
                    name,
                    instruction,
                    prompt,
                    echo
                ) { response ->
                    if (inFlight.remove(token) != null) {
                        _pending.update { m -> m - token }
                        deferred.complete(response)
                    }
                })
            }
            deferred.await()
        }

    /**
     * Resolves the possibly still-blocked [requestResponse] with an empty response. Empty rather than
     * throwing: the server takes it as a failed answer and fails auth cleanly, which is the honest outcome
     * for a dead attempt. Safe to call unconditionally once an attempt ends.
     *
     * Two callers, covering different situations. [SessionManager.attemptConnect]'s `finally` is
     * ordinary cleanup; `SessionManager.closeSession` is the one that can free a thread still blocked
     * on a prompt that is on screen. The dialog's Cancel button resolves a live prompt a third way, by
     * calling [KeyboardInteractivePrompt.respond] directly.
     */
    fun cancel(token: Any) {
        labels.remove(token) // re-attached by label() before the next attempt on this prompter, if any
        val deferred = inFlight.remove(token)
        if (deferred != null) {
            _pending.update { it - token }
            deferred.complete("")
        }
    }

    /** One per attempt; it is also the key [label] and [cancel] take. */
    fun newPrompter(): Prompter =
        object : Prompter {
            override fun respond(name: String, instruction: String, prompt: String, echo: Boolean): String =
                requestResponse(this, name, instruction, prompt, echo)
        }
}
