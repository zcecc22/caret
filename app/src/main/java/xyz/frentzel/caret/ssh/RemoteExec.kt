package xyz.frentzel.caret.ssh

import android.content.Context
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** A command emitting 100 MB must not be buffered whole. */
internal const val CAPTURE_STREAM_CAP_BYTES = 256 * 1024

internal const val CAPTURE_TIMEOUT_MS = 120_000L

/**
 * [stdout]/[stderr] arrive already capped to [CAPTURE_STREAM_CAP_BYTES]; the truncation flags let
 * the caller append its own marker, which is a storage concern rather than this class's.
 *
 * [error] replaces [exitStatus] when the run never reached the command at all - a connect, auth or
 * host-key failure, or the timeout. The two are never both set.
 */
data class CaptureResult(
    val stdout: String,
    val stderr: String,
    val stdoutTruncated: Boolean,
    val stderrTruncated: Boolean,
    val exitStatus: Int?,
    val error: String?,
)

/**
 * One-shot `exec()` over a fresh connection, used by [KeyEnrolment]. It connects through the same
 * path an interactive session uses and checks the host key against the same `known_hosts`, raising
 * the same foreground prompts (host key, keyboard-interactive) and blocking until they are answered.
 */
@Singleton
class RemoteExec
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val hostVerificationGate: HostVerificationGate,
    private val keyboardInteractiveGate: KeyboardInteractiveGate,
) {
    /** A test seam: the live-server tests cannot wait two minutes for a hung command. */
    @VisibleForTesting
    internal var timeoutMs: Long = CAPTURE_TIMEOUT_MS

    /**
     * Runs [command] through `Session.exec` - no PTY, no shell, no emulator - and disconnects
     * afterwards either way. Capture mode is always a one-shot connection.
     *
     * [command] is sent verbatim, so anything user-supplied in it must already be quoted (see
     * posixQuote). [runLabel] is display text for the host-key and keyboard-interactive dialogs,
     * so someone asked to trust a key mid-run knows what asked.
     *
     * Every hop in [hops] uses the same verifier as the target.
     */
    suspend fun runCapture(
        runLabel: String,
        hostname: String,
        port: Int,
        username: String,
        authMethod: AuthMethod,
        command: String,
        hops: List<ProxyHop> = emptyList(),
    ): CaptureResult {
        val knownHosts = TofuKnownHostsVerifier(
            File(context.filesDir, KNOWN_HOSTS_FILE_NAME),
            hostVerificationGate,
            0L,
            runLabel
        )
        (authMethod as? AuthMethod.KeyboardInteractive)?.let {
            keyboardInteractiveGate.label(
                it.provider,
                runLabel
            )
        }
        return try {
            connectExecCapture(hostname, port, username, authMethod, command, knownHosts, hops)
        } finally {
            // Every caller must do this once the attempt ends, whether or not a prompt was ever
            // raised; see HostVerificationGate/KeyboardInteractiveGate's class docs.
            knownHosts.cancel()
            (authMethod as? AuthMethod.KeyboardInteractive)?.let { keyboardInteractiveGate.cancel(it.provider) }
        }
    }

    private suspend fun connectExecCapture(
        hostname: String,
        port: Int,
        username: String,
        authMethod: AuthMethod,
        command: String,
        hostKeyVerifier: HostKeyVerifier,
        hops: List<ProxyHop> = emptyList(),
    ): CaptureResult =
        withContext(Dispatchers.IO) {
            val ssh = newSshClient()
            var chainResources: ProxyChainResources = ProxyChainResources(emptyList(), emptyList())
            // Every jump-host client as soon as it exists: a hop that hangs in key exchange or login
            // has to be closed by the watchdog too, or the run waits out sshj's own timeout.
            val hopClients = ConcurrentHashMap.newKeySet<SSHClient>()
            val deadlineMs = timeoutMs
            val timedOut = AtomicBoolean(false)
            try {
                coroutineScope {
                    // Not withTimeoutOrNull: cancellation is cooperative and never reaches the
                    // reader blocked in stream.read(). Closing the transport is what unblocks it.
                    val watchdog = launch {
                        delay(deadlineMs)
                        timedOut.set(true)
                        runCatching { ssh.disconnect() }
                        hopClients.forEach { runCatching { it.disconnect() } }
                    }
                    try {
                        // hops is empty for the common no-jump case, where this is a plain connect.
                        chainResources = connectChainAndAuthenticate(
                            ssh,
                            hops,
                            hostname,
                            port,
                            username,
                            authMethod,
                            hostKeyVerifier,
                            checkOpen = { if (timedOut.get()) throw IOException("Timed out") },
                            onHopClient = { hopClients += it },
                        )
                        execAndCollect(ssh, command)
                    } finally {
                        watchdog.cancel()
                    }
                }
            } catch (e: Exception) {
                if (timedOut.get()) {
                    CaptureResult(
                        "",
                        "",
                        false,
                        false,
                        null,
                        error = "Timed out after ${deadlineMs / 1000}s"
                    )
                } else {
                    // describeConnectFailure rewrites sshj's misleading auth wording.
                    CaptureResult(
                        "",
                        "",
                        false,
                        false,
                        null,
                        error = describeConnectFailure(e, authMethod)
                    )
                }
            } finally {
                runCatching { ssh.disconnect() }
                // After ssh itself, per ProxyChainResources.disconnect's doc; no-op with no hops.
                runCatching { chainResources.disconnect() }
            }
        }
}

/**
 * One `exec` channel on an already-connected, already-authenticated [ssh]: run [command], read both
 * streams to EOF (capped), collect the exit status, close the channel. Both streams are drained
 * concurrently (a command that fills the stderr window while this reads stdout deadlocks
 * otherwise), the exit status is only readable after `join`, and the channel is closed on every
 * path. No timeout of its own: [RemoteExec] owns that.
 */
internal suspend fun execAndCollect(ssh: SSHClient, command: String): CaptureResult =
    coroutineScope {
        // Must stay the plain call: the forwarding session subclass here would extend agent
        // forwarding into the headless runner.
        val session = ssh.startSession()
        try {
            val cmd = session.exec(command)
            val stdoutDeferred = async { readCapped(cmd.inputStream, CAPTURE_STREAM_CAP_BYTES) }
            val stderrDeferred = async { readCapped(cmd.errorStream, CAPTURE_STREAM_CAP_BYTES) }
            val (stdout, stdoutTruncated) = stdoutDeferred.await()
            val (stderr, stderrTruncated) = stderrDeferred.await()
            runCatching { cmd.join(10, TimeUnit.SECONDS) }
            CaptureResult(
                stdout,
                stderr,
                stdoutTruncated,
                stderrTruncated,
                cmd.exitStatus,
                error = null
            )
        } finally {
            runCatching { session.close() }
        }
    }

/**
 * Reads [stream] to EOF, keeping at most [capBytes] of it. Once the cap is hit, further bytes are
 * still read and discarded instead of stopping outright: closing the stream early would leave the
 * remote command's writes blocked against a full SSH channel window instead of letting it finish
 * and report a real exit status. Memory stays bounded to `O(capBytes)` however much the remote
 * writes.
 */
private fun readCapped(stream: InputStream, capBytes: Int): Pair<String, Boolean> {
    val buffer = ByteArrayOutputStream(minOf(capBytes, 8192))
    val chunk = ByteArray(8192)
    var truncated = false
    while (true) {
        val read = stream.read(chunk)
        if (read < 0) break
        val remaining = capBytes - buffer.size()
        if (remaining <= 0) {
            truncated = true
        } else if (read > remaining) {
            buffer.write(chunk, 0, remaining)
            truncated = true
        } else {
            buffer.write(chunk, 0, read)
        }
    }
    return buffer.toString(Charsets.UTF_8.name()) to truncated
}
