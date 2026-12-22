package xyz.frentzel.caret.ssh

import net.schmizz.sshj.common.DisconnectReason
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.userauth.UserAuthException
import xyz.frentzel.caret.ssh.fido.SecurityKeyFailed
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefusal
import xyz.frentzel.caret.ssh.fido.SecurityKeyRefused
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

private const val SSHJ_EXHAUSTED_MESSAGE = "Exhausted available authentication methods"

/**
 * sshj reports a plain wrong password as "Exhausted available authentication methods", which
 * describes its own loop over candidate methods and so reads like a missing algorithm or provider.
 * That sent one debugging session after an imaginary R8 regression while the server's log had the
 * same event as `Failed password`.
 *
 * Matching a library's literal string is fragile across upgrades, but it is tolerable here because
 * of how it breaks: a reworded sshj release stops matching and the original message reaches the
 * user, which is where this started. The replacement claims only what sshj actually reports, that
 * the server rejected the attempt, and offers the username as a suspect because a wrong one fails
 * identically.
 *
 * Everything else passes through. sshj's other failures already name their cause, and friendlier
 * phrasing would cost the diagnosis.
 */
internal fun describeConnectFailure(e: Throwable, authMethod: AuthMethod): String {
    e.causes().filterIsInstance<SecurityKeyRefused>().firstOrNull()?.let {
        return when (it.reason) {
            SecurityKeyRefusal.NO_SCREEN -> "Signing in needs your security key and Caret wasn't on screen to ask for it."
            SecurityKeyRefusal.CANCELLED -> "Signing in with the security key was cancelled."
            SecurityKeyRefusal.TIMED_OUT -> "No security key was connected in time."
        }
    }
    e.causes().filterIsInstance<SecurityKeyFailed>().firstOrNull()?.let { return it.message ?: "The security key failed." }
    return when (e.signRefusal()) {
        SignRefusal.NO_SCREEN -> "Signing in needs your fingerprint and Caret wasn't on screen to ask."
        SignRefusal.DECLINED -> "You refused the signature."
        SignRefusal.TIMED_OUT -> "The fingerprint prompt timed out."
        SignRefusal.CANCELLED -> "The fingerprint prompt was cancelled."
        null -> describeOtherFailure(e, authMethod)
    }
}

private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause }.take(10)

private fun describeOtherFailure(e: Throwable, authMethod: AuthMethod): String =
    when {
        e is UserAuthException && e.message == SSHJ_EXHAUSTED_MESSAGE ->
            when (authMethod) {
                is AuthMethod.Password -> "Authentication failed - the server rejected that username or password."
                is AuthMethod.PrivateKey -> "Authentication failed - the server rejected that username or key."
                is AuthMethod.HardwareKey -> "Authentication failed - the server rejected that username or key."
                // The username was already accepted, or the method would not have prompted.
                is AuthMethod.KeyboardInteractive -> "Authentication failed - the server rejected that response."
            }
        // The stock JDK messages are too bare to stand alone: "Connection refused" with no subject,
        // a bare hostname, and "Timeout expired: 30000 MILLISECONDS".
        e is ConnectException -> "Could not reach the server - nothing accepted a connection on that host and port."
        e is UnknownHostException -> "Could not find that host - the name did not resolve."
        e is SocketTimeoutException -> "The server did not respond in time."
        else -> e.message ?: "Connection failed"
    }

/**
 * Whether trying the same connection again can only fail the same way: the user refused or ignored
 * a signature prompt, refused the host key, the server rejected the login, or the login needs a
 * security key. A fingerprint signature that could not be asked for (Caret off screen) or was
 * cancelled is not final: the next attempt may ask.
 */
internal fun Throwable.makesRetryPointless(): Boolean {
    // Every attempt with a security key needs the user's hand on it: retrying on a backoff would
    // only ask again (or, off screen, fail again). The user retries from the session instead.
    if (causes().any { it is SecurityKeyRefused || it is SecurityKeyFailed }) return true
    return when (signRefusal()) {
        SignRefusal.DECLINED, SignRefusal.TIMED_OUT -> true
        SignRefusal.NO_SCREEN, SignRefusal.CANCELLED -> false
        null -> generateSequence(this) { it.cause }.any {
            it is UserAuthException ||
                (it is TransportException && it.disconnectReason == DisconnectReason.HOST_KEY_NOT_VERIFIABLE)
        }
    }
}
