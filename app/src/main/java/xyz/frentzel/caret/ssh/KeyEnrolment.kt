package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.core.util.posixQuote

internal const val ENROLMENT_OK_MARKER = "CARET_ENROLL_OK"
internal const val ENROLMENT_FAIL_MARKER = "CARET_ENROLL_FAIL"

data class KeyEnrolmentResult(val success: Boolean, val message: String)

/**
 * `ssh-copy-id` over an already-authenticated session: one POSIX shell command through
 * [RemoteExec.runCapture] rather than a second exec path. Nothing sshj-specific lives here.
 *
 * The API takes a public key line and has no parameter through which private key material could
 * arrive. The command greps for the [posixQuote]d line before appending, so it is idempotent, and
 * it only ever appends.
 *
 * Success is decided by a marker in stdout over the exit status, and that is no shortcut.
 * `A && B || C` exits with whichever of `B`/`C` ran last, and both are `echo`, so the status is 0
 * whether the read-back found the key or not. A failed `mkdir`/`chmod`/`touch` never reaches either `echo`,
 * leaving stdout with neither marker, which also counts as failure.
 */
class KeyEnrolment(private val remoteExec: RemoteExec) {
    /**
     * Enrolment rides on [authMethod], the host's existing authentication, instead of establishing new
     * trust. [hops] is needed because a host behind a bastion has to be dialled the way a normal
     * connect would dial it.
     */
    suspend fun enroll(
        runLabel: String,
        hostname: String,
        port: Int,
        username: String,
        authMethod: AuthMethod,
        publicKeyLine: String,
        hops: List<ProxyHop> = emptyList(),
        policy: CryptoPolicy = CryptoPolicy.MODERN,
    ): KeyEnrolmentResult {
        val command = enrolmentCommand(publicKeyLine)

        val result =
            remoteExec.runCapture(runLabel, hostname, port, username, authMethod, command, hops, policy)
        return when {
            result.error != null -> KeyEnrolmentResult(false, result.error)
            ENROLMENT_OK_MARKER in result.stdout && ENROLMENT_FAIL_MARKER !in result.stdout ->
                KeyEnrolmentResult(true, "Key installed on $username@$hostname.")

            else ->
                KeyEnrolmentResult(
                    false,
                    buildString {
                        append("Could not confirm the Key was installed (exit ${result.exitStatus ?: "unknown"}).")
                        if (result.stderr.isNotBlank()) append(" ").append(result.stderr.take(500))
                    },
                )
        }
    }
}

/**
 * The one shell command [KeyEnrolment.enroll] runs: idempotent, append-only, and it never splits or
 * joins an existing line. Prints [ENROLMENT_OK_MARKER] only if the key reads back afterwards.
 */
internal fun enrolmentCommand(publicKeyLine: String): String {
    val key = publicKeyLine.trim()
    require(key.isNotEmpty() && !key.contains('\n')) { "publicKeyLine must be a single non-blank line" }
    val quotedKey = posixQuote(key)
    return "mkdir -p ~/.ssh && chmod 700 ~/.ssh && touch ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys && " +
        // A file whose last line has no newline would get the key glued onto that line,
        // corrupting the existing key; terminate it first, as ssh-copy-id does.
        "(grep -qxF -- $quotedKey ~/.ssh/authorized_keys || " +
        "{ { [ ! -s ~/.ssh/authorized_keys ] || [ -z \"\$(tail -c 1 ~/.ssh/authorized_keys)\" ] || echo >> ~/.ssh/authorized_keys; } && " +
        "printf '%s\\n' $quotedKey >> ~/.ssh/authorized_keys; }) && " +
        "grep -qxF -- $quotedKey ~/.ssh/authorized_keys && echo $ENROLMENT_OK_MARKER || echo $ENROLMENT_FAIL_MARKER"
}
