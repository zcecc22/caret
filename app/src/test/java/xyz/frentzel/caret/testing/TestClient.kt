package xyz.frentzel.caret.testing

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.HostVerificationRequest
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.KeyboardInteractivePrompt
import xyz.frentzel.caret.ssh.TofuKnownHostsVerifier

/**
 * Plays the user in front of a host-key dialog: answers every request [HostVerificationGate] raises
 * with [decide], and records each one. Polls, as the dialog would only be seen on the next frame.
 */
class HostKeyAnswerer(
    private val gate: HostVerificationGate,
    private val decide: (HostVerificationRequest) -> Boolean = { true },
) : AutoCloseable {
    val seen = CopyOnWriteArrayList<HostVerificationRequest>()

    @Volatile
    private var running = true

    private val worker = thread(isDaemon = true, name = "host-key-answerer") {
        while (running) {
            gate.pending.value.values.forEach { request ->
                seen += request
                request.decide(decide(request))
            }
            Thread.sleep(2)
        }
    }

    override fun close() {
        running = false
        worker.join(1_000)
    }
}

/** The keyboard-interactive dialog's user: answers each prompt from [answers], keyed by prompt text. */
class KiAnswerer(
    private val gate: KeyboardInteractiveGate,
    private val answers: Map<String, String>,
) : AutoCloseable {
    val seen = CopyOnWriteArrayList<KeyboardInteractivePrompt>()

    @Volatile
    private var running = true

    private val worker = thread(isDaemon = true, name = "ki-answerer") {
        while (running) {
            gate.pending.value.values.forEach { prompt ->
                seen += prompt
                prompt.respond(answers[prompt.prompt] ?: "")
            }
            Thread.sleep(2)
        }
    }

    override fun close() {
        running = false
        worker.join(1_000)
    }
}

/** The app's one host-key verifier, on a `known_hosts` file inside [dir]. */
fun verifierIn(dir: File, gate: HostVerificationGate, label: String = "test"): TofuKnownHostsVerifier =
    TofuKnownHostsVerifier(File(dir, "known_hosts"), gate, 0L, label)
