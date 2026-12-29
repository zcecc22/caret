package xyz.frentzel.caret.ssh

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import xyz.frentzel.caret.ssh.port.AgentHandler
import xyz.frentzel.caret.ssh.port.SshStreams
import xyz.frentzel.caret.ssh.sign.SshSigner
import xyz.frentzel.caret.ssh.wire.SshPublicKey

/**
 * How long the next request waits while the user is asked whether to stop: its prompt would cover the
 * question. Then it is asked as usual, or an unanswered question would hold up everything.
 */
private const val QUESTION_MS = 15_000L

/**
 * The agent one connection forwards: which Keys it offers, the channels the server opened to it, and
 * their end. [owner] is the connection, which Signature prompts are raised and cancelled for, and
 * [awayNotice] tells the user of one while Caret is off the screen. [onDeclined] is told when the user
 * refuses one, to ask whether to [stop] or [keep] the forwarding.
 */
internal class SessionAgent(
    private val owner: Any,
    private val scope: CoroutineScope,
    private val log: SignatureLog = SignatureLog.None,
    private val awayNotice: (SignPrompt) -> AwayNotice? = { null },
    private val onDeclined: () -> Unit = {},
    private val onRefused: () -> Unit,
) {
    // Read off the UI thread by the serve loops, so replaced and never changed in place.
    @Volatile private var keys: List<AgentKey> = emptyList()
    @Volatile private var host = ""
    @Volatile private var nameOf: (SshPublicKey) -> String? = { null }
    @Volatile private var commands: RemoteCommands? = null
    @Volatile private var active = false
    @Volatile private var stopped = false

    /** Open from a refusal until the user says whether the forwarding goes on. */
    @Volatile private var question: CompletableDeferred<Unit>? = null
    private val jobs = ConcurrentHashMap.newKeySet<Job>()
    private val channels = ConcurrentHashMap.newKeySet<SshStreams>()

    // Set up before the shell opens: the backend may hand over a channel the moment the server
    // accepts the request. A disconnect() racing this is caught by connect()'s ensureOpen().
    // [exec] runs a command on the server, over the same connection.
    fun handlerFor(
        offered: List<AgentKey>,
        host: String,
        exec: (String) -> SshStreams,
        nameOf: (SshPublicKey) -> String?,
    ): AgentHandler {
        keys = offered
        this.host = host
        this.nameOf = nameOf
        commands = RemoteCommands(scope, exec)
        active = true
        // Stopped while still connecting: nothing is offered then.
        if (stopped) takeKeysBack()
        return object : AgentHandler {
            override fun open(channel: SshStreams) = serve(channel)

            override fun refused() {
                end()
                onRefused()
            }
        }
    }

    // Throwing makes the backend send an open failure, which is how a channel arriving after
    // teardown is turned away.
    private fun serve(channel: SshStreams) {
        channels.add(channel)
        if (!active) {
            channels.remove(channel)
            throw IOException("agent forwarding has ended")
        }
        // ponytail: no read timeout, so a channel the server opens and never writes to holds one IO
        // thread until disconnect; the backend's cap on agent channels bounds that. A read timeout
        // per client would time out the idle shell too, so the upgrade is a per-channel watchdog
        // that closes the channel.
        val job = scope.launch(Dispatchers.IO) {
            try {
                serveAgent(channel.input, channel.output, { keys }, ::approve)
            } finally {
                // After end(), which has already queued this channel's close, it is no longer here.
                if (channels.remove(channel)) runCatching { channel.close() }
            }
        }
        jobs.add(job)
        job.invokeOnCompletion { jobs.remove(job) }
    }

    /** A signer that asks first, if the Key does, or null once forwarding has ended. */
    private fun approve(key: AgentKey, request: AgentRequest): SshSigner? {
        question?.let { runBlocking { withTimeoutOrNull(QUESTION_MS) { it.await() } } }
        val approval = key.signApproval
        // Only for a prompt: a Key that signs without asking isn't worth a command on the server.
        val found = if (approval != null || key.securityKey != null) commands?.find(request).orEmpty() else emptyList()
        val git = (request as? AgentRequest.Signed)?.let { commands?.gitContent(it, found) }
        val asked = describe(request, host, key.label, found, git, nameOf)
        val command = found.joinToString(" or ") { it.shown }.ifEmpty { null }
        // The channel can outlive end() by one request: nothing is signed after it.
        if (keys.isEmpty()) return null
        val away = awayNotice(asked.prompt)
        val signer = key.signerFor(owner, asked.prompt.text, away)
        val asking = if (approval == null) {
            signer
        } else {
            gatedSigner(signer) { begun -> approval.gate.confirm(owner, asked.prompt.copy(unlocks = begun), away) }
        }
        return askingAfterRefusal(withheldAfterEnd(asking).recordedIn(log, asked.purpose, host, command))
    }

    private fun askingAfterRefusal(signer: SshSigner) = object : SshSigner by signer {
        override fun sign(algorithm: String, data: ByteArray): ByteArray = try {
            signer.sign(algorithm, data)
        } catch (e: IOException) {
            if (e.isUsersRefusal() && keys.isNotEmpty()) {
                question?.complete(Unit)
                question = CompletableDeferred()
                onDeclined()
            }
            throw e
        }
    }

    /** The user refused one request, and lets the server go on asking. */
    fun keep() {
        question?.complete(Unit)
    }

    /** The Keys can be taken back between the check above and the prompt, whose request cancelling then misses. */
    private fun withheldAfterEnd(signer: SshSigner) = object : SshSigner by signer {
        override fun sign(algorithm: String, data: ByteArray): ByteArray {
            val signature = signer.sign(algorithm, data)
            if (keys.isEmpty()) throw SignatureRefused(SignRefusal.CANCELLED)
            return signature
        }
    }

    /**
     * The user took the Keys back, and the Session goes on: so, unlike [end], nothing is closed here.
     * Data the server still sends on a closed channel could fail the whole connection. An open channel
     * offers nothing any more, and a new one is turned away.
     */
    fun stop() {
        stopped = true
        takeKeysBack()
    }

    private fun takeKeysBack() {
        active = false
        val gate = keys.firstNotNullOfOrNull { it.signApproval }?.gate
        val securityKeyGate = keys.firstNotNullOfOrNull { it.securityKey }?.gate
        keys = emptyList()
        question?.complete(Unit)
        gate?.cancel(owner)
        securityKeyGate?.cancel(owner)
    }

    // Forget before cancelling, or a channel can arrive mid-teardown and start a loop nothing will
    // cancel. Cancelling a job cannot interrupt a loop blocked in a channel read, and on the refusal
    // path the transport stays up, so the serve loops are ended here rather than by its teardown.
    // Closing the input stream is a local EOF that frees the read at once; channel.close() alone
    // waits for the peer's reply, which a hostile server can withhold. If the server then sends more
    // on that channel, the library may fail the transport: harmless at teardown, and on the refusal path only a
    // server that opened a channel before refusing can trigger it, ending its own session.
    fun end() {
        takeKeysBack()
        jobs.forEach { it.cancel() }
        ArrayList(channels).also { channels.clear() }.forEach { channel ->
            runCatching { channel.input.close() }
            scope.launch(Dispatchers.IO) { runCatching { channel.close() } }
        }
    }
}
