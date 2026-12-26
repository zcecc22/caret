package xyz.frentzel.caret.ssh

import android.util.Log
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey

/** What a Key was asked to sign, for [SignatureHistory]. Never what was signed, only what for. */
interface SignatureLog {
    /** [requestedBy] is the Host that asked through Agent Forwarding, or null for Caret's own login; [command] is what it said it was running. */
    fun record(key: SshPublicKey, purpose: String, requestedBy: String?, signed: Boolean, command: String? = null)

    /** This log, for what is signed over the Session [id]. */
    fun forSession(id: Long): SignatureLog = this

    object None : SignatureLog {
        override fun record(key: SshPublicKey, purpose: String, requestedBy: String?, signed: Boolean, command: String?) = Unit
    }
}

/** [key] is the Key's fingerprint; [count] requests like this in a row, the last at [atMillis]. */
data class SignatureRecord(
    val key: String,
    val atMillis: Long,
    val purpose: String,
    val requestedBy: String?,
    val signed: Boolean,
    val count: Int = 1,
    val command: String? = null,
    /** The Session it was for, while Caret runs: ids start over with the app, so it isn't saved. */
    val session: Long? = null,
)

/**
 * The last [limit] requests, newest first, in one text [file] that never leaves the phone. Not in the
 * database: it isn't worth a layout change, and losing it loses no Key.
 *
 * Written by the threads that sign. A file that can't be read or written never stops a Signature.
 */
class SignatureHistory(
    private val file: File,
    private val limit: Int = 500,
    private val clock: () -> Long = System::currentTimeMillis,
) : SignatureLog {
    private val state = MutableStateFlow<List<SignatureRecord>?>(null)

    /** Null until [load] has read the file. */
    val records: StateFlow<List<SignatureRecord>?> = state

    /** Blocking, the first time. */
    @Synchronized
    fun load(): List<SignatureRecord> = state.value ?: read().also { state.value = it }

    override fun record(key: SshPublicKey, purpose: String, requestedBy: String?, signed: Boolean, command: String?) =
        record(key, purpose, requestedBy, signed, command, session = null)

    override fun forSession(id: Long) = object : SignatureLog {
        override fun record(key: SshPublicKey, purpose: String, requestedBy: String?, signed: Boolean, command: String?) =
            record(key, purpose, requestedBy, signed, command, session = id)
    }

    @Synchronized
    private fun record(key: SshPublicKey, purpose: String, requestedBy: String?, signed: Boolean, command: String?, session: Long?) {
        val new = SignatureRecord(fingerprintOf(key), clock(), purpose, requestedBy, signed, command = command, session = session)
        val past = load()
        val last = past.firstOrNull()
        // One line for a run of the same request, or a script could push everything else out.
        if (last != null && last.copy(atMillis = new.atMillis, count = 1) == new) {
            replace(listOf(new.copy(count = last.count + 1)) + past.drop(1))
        } else {
            replace((listOf(new) + past).take(limit))
        }
    }

    @Synchronized
    fun forget(keys: Set<String>) = replace(load().filterNot { it.key in keys })

    /** Drops what belongs to Keys that are gone: at the start, and as each one is deleted. [keys] are fingerprints. */
    suspend fun followKeys(keys: Flow<Set<String>>) {
        var known: Set<String>? = null
        keys.collect { current ->
            forget((known ?: load().map { it.key }.toSet()) - current)
            known = current
        }
    }

    private fun replace(records: List<SignatureRecord>) {
        if (records == state.value) return
        state.value = records
        runCatching {
            val whole = File(file.path + ".tmp")
            whole.writeText(records.joinToString("") { line(it) + "\n" })
            check(whole.renameTo(file)) { "rename failed" }
        }.onFailure { Log.w("SignatureHistory", "not saved: ${it.message}") }
    }

    private fun read(): List<SignatureRecord> =
        runCatching { if (file.exists()) file.readLines().mapNotNull(::parse).take(limit) else emptyList() }.getOrDefault(emptyList())

    private fun line(r: SignatureRecord) = listOf(
        r.atMillis.toString(), r.count.toString(), if (r.signed) "1" else "0", r.key, r.purpose, r.requestedBy.orEmpty(), r.command.orEmpty(),
    ).joinToString("\t") { URLEncoder.encode(it, "UTF-8") }

    private fun parse(line: String): SignatureRecord? = runCatching {
        val fields = line.split('\t').map { URLDecoder.decode(it, "UTF-8") }
        val (at, count, signed, key, purpose) = fields
        SignatureRecord(
            key, at.toLong(), purpose, fields[5].ifEmpty { null }, signed == "1", count.toInt(), fields[6].ifEmpty { null },
        )
    }.getOrNull()

    companion object {
        /** A Certificate is filed under its Key. */
        fun fingerprintOf(key: SshPublicKey): String = (key.certificate?.key ?: key).sha256Fingerprint
    }
}

/** This signer, with each request written to [log]: signed, or not, whatever stopped it. */
internal fun SshSigner.recordedIn(log: SignatureLog, purpose: String, requestedBy: String?, command: String? = null): SshSigner {
    val signer = this
    return object : SshSigner by signer {
        override fun sign(algorithm: String, data: ByteArray): ByteArray {
            var signed = false
            try {
                return signer.sign(algorithm, data).also { signed = true }
            } finally {
                log.record(signer.publicKey, purpose, requestedBy, signed, command)
            }
        }
    }
}
