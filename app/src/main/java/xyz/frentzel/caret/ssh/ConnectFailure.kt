package xyz.frentzel.caret.ssh

import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import xyz.frentzel.caret.ssh.fido.SecurityKeyFailed
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefusal
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefused
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import xyz.frentzel.caret.ssh.port.SshHostKeyRejected
import xyz.frentzel.caret.ssh.port.SshNegotiationFailed

/**
 * The message a failed connection shows. A rejected login ([SshAuthFailed.rejected]) gets plain
 * words: the library's own reads like a missing algorithm or provider (sshj: "Exhausted available
 * authentication methods"), which once sent a debugging session after an imaginary R8 regression
 * while the server's log said `Failed password`. It claims only that the server rejected the
 * attempt, and names the username as a suspect because a wrong one fails identically.
 *
 * Everything else passes through: the library's other failures already name their cause, and
 * friendlier phrasing would cost the diagnosis.
 */
internal fun describeConnectFailure(e: Throwable, authMethod: AuthMethod): String {
    e.causes().filterIsInstance<SecurityKeyRefused>().firstOrNull()?.let {
        return when (it.reason) {
            SecurityKeyRefusal.NO_SCREEN -> "Signing in needs your Security Key and Caret wasn't on screen to ask for it."
            SecurityKeyRefusal.CANCELLED -> "Signing in with the Security Key was cancelled."
            SecurityKeyRefusal.TIMED_OUT -> "No Security Key was connected in time."
        }
    }
    e.causes().filterIsInstance<SecurityKeyFailed>().firstOrNull()?.let { return it.message ?: "The Security Key failed." }
    e.causes().filterIsInstance<HardwareKeyLost>().firstOrNull()?.let { return it.message!! }
    return when (e.signRefusal()) {
        SignRefusal.NO_SCREEN -> "Signing in needs your fingerprint and Caret wasn't on screen to ask."
        SignRefusal.DECLINED -> "You refused the Signature."
        SignRefusal.TIMED_OUT -> "The fingerprint prompt timed out."
        SignRefusal.CANCELLED -> "The fingerprint prompt was cancelled."
        SignRefusal.UNAVAILABLE ->
            "Android couldn't check your fingerprint. The sensor may be locked after too many attempts: unlock the phone with its PIN, then try again."
        null -> describeOtherFailure(e, authMethod)
    }
}

private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(10)

private fun describeOtherFailure(e: Throwable, authMethod: AuthMethod): String =
    when {
        e is SshAuthFailed && e.rejected ->
            when (authMethod) {
                is AuthMethod.Password -> "Authentication failed: the Server rejected that Username or Password."
                is AuthMethod.PrivateKey -> "Authentication failed: the Server rejected that Username or Key."
                is AuthMethod.HardwareKey -> "Authentication failed: the Server rejected that Username or Key."
                // The username was already accepted, or the method would not have prompted.
                is AuthMethod.KeyboardInteractive -> "Authentication failed: the Server rejected that response."
            }
        // The library lists both sides' algorithms, which says nothing to most people; the fix is a
        // setting on the server, so name it.
        e.causes().any { it is SshNegotiationFailed && it.legacyHelps } ->
            "The Server offers no algorithms Caret accepts. If you trust this Server, turn on Allow Legacy Algorithms in its settings."
        e.causes().any { it is SshNegotiationFailed } ->
            "The Server offers no algorithms Caret supports, not even with Allow Legacy Algorithms."
        // The stock JDK messages are too bare to stand alone: "Connection refused" with no subject,
        // a bare hostname, and "Timeout expired: 30000 MILLISECONDS".
        e is ConnectException -> "Could not reach the Server: nothing accepted a connection on that Host and port."
        e is UnknownHostException -> "Could not find that Host: the name did not resolve."
        e is SocketTimeoutException -> "The Server did not respond in time."
        else -> e.message ?: "Connection failed"
    }

internal const val LOCAL_NETWORK_BLOCKED =
    "Android is blocking Caret from the local network, where this Server is. Allow access to devices on it, then retry."

/**
 * Whether a missing local network permission can be the cause: the first machine, the only one dialled
 * from the phone itself, didn't answer. Refusing the connection is an answer.
 */
internal fun mayBeLocalNetworkBlock(e: Throwable, trace: ConnectTrace?): Boolean =
    trace?.hops?.firstOrNull()?.steps?.get(ConnectStep.REACH) == StepState.FAILED &&
        e.causes().any { it is SocketTimeoutException || it is SocketException } &&
        e.causes().none { it.message?.contains("refused", ignoreCase = true) == true }

/** Why reconnecting stopped, for a notification: fixed wording, so nothing a server sent gets there. */
internal fun Throwable.stopReason(): String = when {
    causes().any { it is SecurityKeyRefused || it is SecurityKeyFailed } -> "Signing in needs your Security Key."
    causes().any { it is HardwareKeyLost } -> "The Key can't be used any more."
    signRefusal() == SignRefusal.DECLINED -> "You refused the Signature."
    signRefusal() == SignRefusal.TIMED_OUT -> "The fingerprint prompt timed out."
    signRefusal() != null -> "Android couldn't check your fingerprint."
    causes().any { it is SshHostKeyRejected } -> "The Server's Host Key wasn't accepted."
    causes().any { it is SshNegotiationFailed } -> "The Server offers no algorithms Caret accepts."
    else -> "Signing in failed."
}

/**
 * Whether trying the same connection again can only fail the same way: the user refused or ignored
 * a signature prompt, refused the host key, the server rejected the login, shares no algorithm with
 * the policy (only a settings change helps), or the login needs a
 * security key. A fingerprint signature that could not be asked for (Caret off screen) or was
 * cancelled is not final: the next attempt may ask.
 */
internal fun Throwable.makesRetryPointless(): Boolean {
    // Every attempt with a security key needs the user's hand on it: retrying on a backoff would
    // only ask again (or, off screen, fail again). The user retries from the session instead.
    if (causes().any { it is SecurityKeyRefused || it is SecurityKeyFailed || it is HardwareKeyLost }) return true
    return when (signRefusal()) {
        SignRefusal.DECLINED, SignRefusal.TIMED_OUT, SignRefusal.UNAVAILABLE -> true
        SignRefusal.NO_SCREEN, SignRefusal.CANCELLED -> false
        null -> causes().any { it is SshAuthFailed || it is SshHostKeyRejected || it is SshNegotiationFailed }
    }
}
