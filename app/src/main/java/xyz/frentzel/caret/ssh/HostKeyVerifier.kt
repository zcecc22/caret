package xyz.frentzel.caret.ssh

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import xyz.frentzel.caret.ssh.knownhosts.KnownHostsEntry
import xyz.frentzel.caret.ssh.knownhosts.MARKER_CERT_AUTHORITY
import xyz.frentzel.caret.ssh.knownhosts.MARKER_REVOKED
import xyz.frentzel.caret.ssh.knownhosts.hostString
import xyz.frentzel.caret.ssh.knownhosts.readKnownHosts
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import java.io.File
import java.security.PublicKey
import java.util.concurrent.ConcurrentHashMap

/** OpenSSH's `SHA256:` shape of a JCA key. */
fun sha256Fingerprint(key: PublicKey): String = SshPublicKey.of(key).sha256Fingerprint

/**
 * [sessionLabel] is what a multi-tab UI shows against this decision. Two sessions can prompt at
 * once while only one dialog is on screen, and the raw [sessionId] doesn't tell the user which
 * server they are about to trust a key for.
 */
data class HostVerificationRequest(
    val sessionId: Long,
    val sessionLabel: String,
    val hostname: String,
    val keyType: String,
    val fingerprint: String,
    val isMismatch: Boolean,
    /** On a mismatch, the Fingerprints known_hosts trusted for this host and key type; empty if only a CA did. */
    val previousFingerprints: List<String> = emptyList(),
    val decide: (accept: Boolean) -> Unit,
)

/**
 * Bridges [TofuKnownHostsVerifier], which runs synchronously on the SSH backend's transport thread
 * inside key exchange, to a Compose dialog on the main thread. [requestDecision]
 * blocks that thread until the UI decides or [cancel] fires for the same [attemptToken].
 *
 * [cancel] matters because the coroutine calling `ssh.connect()` waits on sshj's own 30s timeout,
 * which has nothing to do with how long a human takes over a fingerprint. If that fires with a
 * decision still pending, the transport thread stays blocked with no idea the attempt is dead, and
 * honouring the decision afterwards means permanently trusting whatever key raised the mismatch: an
 * ignored dialog outlives its timed-out connection and "connect anyway" still writes `known_hosts`.
 * Every caller must [cancel] its token when the attempt ends.
 *
 * [inFlight] is keyed per attempt because several sessions can be open at once, each checking on
 * its own thread. That uniqueness makes a stale [cancel] a harmless no-op.
 */
class HostVerificationGate {
    private val _pending = MutableStateFlow<Map<Any, HostVerificationRequest>>(emptyMap())
    val pending: StateFlow<Map<Any, HostVerificationRequest>> = _pending

    private val inFlight = ConcurrentHashMap<Any, CompletableDeferred<Boolean>>()

    /** Unique to the attempt asking; typically the `TofuKnownHostsVerifier` instance itself. */
    fun requestDecision(
        attemptToken: Any,
        sessionId: Long,
        sessionLabel: String,
        hostname: String,
        keyType: String,
        fingerprint: String,
        isMismatch: Boolean,
        previousFingerprints: List<String> = emptyList(),
    ): Boolean =
        runBlocking {
            val deferred = CompletableDeferred<Boolean>()
            inFlight[attemptToken] = deferred
            _pending.update {
                it + (attemptToken to HostVerificationRequest(
                    sessionId,
                    sessionLabel,
                    hostname,
                    keyType,
                    fingerprint,
                    isMismatch,
                    previousFingerprints,
                ) { accepted ->
                    if (inFlight.remove(attemptToken) != null) {
                        _pending.update { m -> m - attemptToken }
                        deferred.complete(accepted)
                    }
                })
            }
            deferred.await()
        }

    /**
     * Dismisses the dialog and resolves the possibly still-blocked [requestDecision] with `false`: a
     * dead attempt rejects the host key rather than leaving anything hanging. Safe to call
     * unconditionally once an attempt ends.
     */
    fun cancel(attemptToken: Any) {
        val deferred = inFlight.remove(attemptToken)
        if (deferred != null) {
            _pending.update { it - attemptToken }
            deferred.complete(false)
        }
    }

    /**
     * [cancel] for every request raised by [sessionId], for closing a tab mid-dialog. The attempt's own
     * cancel only runs once its connect unwinds, which a blocked KEX can hold off until its timeout,
     * leaving a trust dialog up for a session that no longer exists.
     */
    fun cancelSession(sessionId: Long) {
        _pending.value.filterValues { it.sessionId == sessionId }.keys.forEach(::cancel)
    }
}

// One verifier per connection attempt, each with its own snapshot of the file; the rewrite in
// revokeLocked() must not race another session's append.
private val knownHostsLock = Any()

private const val TAG = "TofuKnownHostsVerifier"

/**
 * Unknown host raises a TOFU dialog; a matching host with a different key raises the hard-block
 * dialog through the same gate. Acceptance either way appends the entry, so the next connection
 * needs no prompt. A key a `@revoked` line names is refused outright, never offered for replacement.
 *
 * The sole host key verifier in the app. There is no `PromiscuousVerifier` anywhere.
 */
open class TofuKnownHostsVerifier(
    val file: File,
    private val gate: HostVerificationGate,
    private val sessionId: Long,
    private val sessionLabel: String
) : HostKeyCheck {

    /** This attempt's snapshot of the file, read once and kept in step with what it writes. */
    private val entries: MutableList<KnownHostsEntry> = synchronized(knownHostsLock) { readKnownHosts(file).toMutableList() }

    override fun verify(hostname: String, port: Int, key: SshPublicKey): Boolean {
        val host = hostString(hostname, port)
        val snapshot = synchronized(entries) { entries.toList() }
        if (snapshot.any { it.revokes(host, key) }) {
            Log.w(TAG, "host key for $host is revoked by known_hosts")
            return false
        }
        val applicable = snapshot.filter { it.appliesTo(key.type, host) }
        if (applicable.any { it.trusts(key, hostname) }) return true
        return if (applicable.isNotEmpty()) hostKeyChangedAction(host, key) else hostKeyUnverifiableAction(host, key)
    }

    override fun knownKeyTypes(hostname: String, port: Int): List<String> {
        val host = hostString(hostname, port)
        return synchronized(entries) { entries.filter { it.matchesHost(host) }.flatMap { it.knownTypes() } }
    }

    /** [hostname] is the `known_hosts` host string, `[host]:port` for a port other than 22. */
    protected open fun hostKeyUnverifiableAction(hostname: String, key: SshPublicKey): Boolean {
        val accepted = gate.requestDecision(
            this,
            sessionId,
            sessionLabel,
            hostname,
            key.type,
            key.sha256Fingerprint,
            isMismatch = false
        )
        if (accepted) persist(hostname, key, revokeSuperseded = false)
        return accepted
    }

    protected open fun hostKeyChangedAction(hostname: String, key: SshPublicKey): Boolean {
        val accepted = gate.requestDecision(
            this,
            sessionId,
            sessionLabel,
            hostname,
            key.type,
            key.sha256Fingerprint,
            isMismatch = true,
            // What was trusted before, so the dialog can show both: a Fingerprint alone can't be
            // compared with anything.
            previousFingerprints = synchronized(entries) {
                entries.filter { it.isPlain && it.appliesTo(key.type, hostname) }.mapNotNull { it.key?.sha256Fingerprint }.distinct()
            },
        )
        if (accepted) persist(hostname, key, revokeSuperseded = true)
        return accepted
    }

    /**
     * [revokeSuperseded] only on the changed-key path: [verify] accepts if ANY entry for the host
     * matches, so appending without dropping the old one keeps trusting the key whose possible
     * compromise is why it rotated. TOFU has no prior entry to revoke.
     *
     * Only the same key type is dropped - a mismatch only fires for the type that failed to verify,
     * and SSH negotiates one algorithm per connection, so other types were never implicated.
     */
    private fun persist(hostname: String, key: SshPublicKey, revokeSuperseded: Boolean) {
        runCatching {
            synchronized(knownHostsLock) {
                if (revokeSuperseded) revokeLocked(hostname, key.type)
                val entry = KnownHostsEntry.of(null, hostname, key)
                file.appendText(entry.line + "\n")
                // Also into this snapshot, or a rekey on this same connection would still see the
                // host as unverifiable.
                synchronized(entries) { entries.add(entry) }
            }
        }.onFailure { Log.w(TAG, "failed to persist known_hosts entry for $hostname", it) }
    }

    /**
     * Re-reads the file rather than this instance's snapshot: that can be stale by now. Only plain
     * rows are dropped: removing a `@revoked` or `@cert-authority` row would re-trust a blacklisted
     * key or break a CA. Also drops matches from the snapshot, or a rekey on this same connection
     * would still accept the just-revoked key. Only [persist] calls this, already holding
     * [knownHostsLock].
     */
    private fun revokeLocked(hostname: String, type: String) {
        fun isStale(entry: KnownHostsEntry) = entry.isPlain && entry.appliesTo(type, hostname)

        synchronized(entries) { entries.removeAll(::isStale) }

        val current = readKnownHosts(file)
        val stale = current.filter(::isStale)
        if (stale.isEmpty()) return
        rewriteKnownHostsFile(
            file,
            current - stale.toSet(),
            "Could not rewrite known_hosts to drop superseded entry for $hostname"
        )
    }

    /** Call once the attempt this was built for ends, for any reason. */
    fun cancel() {
        gate.cancel(this)
    }
}

/** Temp-file-then-rename, so a death mid-write leaves the old file or the new one, never half of both. */
private fun rewriteKnownHostsFile(file: File, keep: List<KnownHostsEntry>, failureMessage: String) {
    val tmp = File.createTempFile("known_hosts", ".tmp", file.parentFile)
    tmp.bufferedWriter().use { w -> keep.forEach { w.write(it.line); w.newLine() } }
    if (!tmp.renameTo(file)) {
        tmp.delete()
        error(failureMessage)
    }
}

/**
 * One row for the trusted-host-keys settings screen. [marker] surfaces `@revoked`/`@cert-authority`
 * rows rather than hiding them, since removing one of those has a different consequence to removing
 * a plain trust entry.
 */
data class KnownHostRow(
    val line: String,
    val hostDisplay: String,
    val keyType: String,
    val fingerprint: String,
    val marker: String?,
)

/** Every line with a key, as a row; comments and lines that don't parse aren't shown. */
fun listKnownHosts(file: File): List<KnownHostRow> = synchronized(knownHostsLock) {
    readKnownHosts(file).mapNotNull { entry ->
        val key = entry.key ?: return@mapNotNull null
        KnownHostRow(
            line = entry.line,
            hostDisplay = if (entry.isHashed) "hashed host" else entry.hostPatterns.orEmpty(),
            keyType = key.type,
            fingerprint = key.sha256Fingerprint,
            marker = entry.marker?.takeIf { it == MARKER_REVOKED || it == MARKER_CERT_AUTHORITY },
        )
    }
}

/**
 * [line] is [KnownHostRow.line], verbatim, so the match is exact. Returns `false` when nothing
 * matched - a stale row a concurrent edit already removed - so the caller can tell that apart from a
 * write failure without catching an exception for the no-op case.
 */
fun removeKnownHost(file: File, line: String): Boolean {
    synchronized(knownHostsLock) {
        val current = readKnownHosts(file)
        val toKeep = current.filterNot { it.line == line }
        if (toKeep.size == current.size) return false
        rewriteKnownHostsFile(file, toKeep, "Could not rewrite known_hosts to remove entry")
        return true
    }
}
