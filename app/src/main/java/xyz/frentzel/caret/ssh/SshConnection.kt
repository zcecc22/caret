package xyz.frentzel.caret.ssh

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSessionClient
import xyz.frentzel.caret.R
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.core.prefs.BellPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.ConnectionException
import net.schmizz.sshj.connection.channel.direct.Parameters
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val LOG_TAG = "SshConnection"
private const val READ_BUFFER_SIZE = 4096

/** See `SshConnection.onBell`. */
private const val BELL_CHANNEL_ID = "bell"
private const val BELL_NOTIFICATION_ID = 2
private const val BELL_VIBRATION_MS = 150L

/**
 * The line sent as a resilient session's first input.
 *
 * It tests `command -v tmux` first so a missing binary explains itself and leaves the login shell
 * running, instead of showing an empty terminal or a "tmux: not found" that reads as a broken
 * connection. `new -A` is the only invocation correct both times: plain `new` fails once the
 * session exists, which is the reattach-after-reconnect case, and plain `attach` fails on the first
 * connection. `exec` replaces the login shell instead of leaving it as a parent, so exiting tmux
 * does not strand an orphan behind it.
 *
 * The session name is fixed, not per-host, so it is one well-known name the user can attach to by
 * hand from any other terminal.
 */
internal const val RESILIENT_SESSION_BOOTSTRAP =
    "command -v tmux >/dev/null 2>&1 && exec tmux new -A -s caret || " +
            "echo '[caret] tmux not found on this host - staying in a plain shell.'"

/**
 * One SSH connection driving one [TerminalEmulator]. Owns the sshj session and shell plus the
 * reader coroutine feeding shell output into the emulator; several coexist under [SessionManager].
 * Host key verification is mandatory: see [connect].
 *
 * TerminalEmulator and [com.termux.terminal.TerminalBuffer] have no internal synchronisation, since
 * upstream assumes a single-threaded caller, so every call into `emulator` - `render` in the draw
 * phase included - is confined to [Dispatchers.Main], and socket I/O stays on [Dispatchers.IO] or
 * throws `NetworkOnMainThreadException`.
 *
 * [onDisconnected] fires once from the reader coroutine when the shell's input stream ends:
 * `clean = true` for a normal EOF, `clean = false` for an `IOException`, covering network loss and
 * sshj's keepalive giving up. It is suppressed when [disconnect] came first.
 */
open class SshConnection(
    private val scope: CoroutineScope,
    private val context: Context,
    private val onDisconnected: (clean: Boolean) -> Unit = {},
    private val onAgentForwardingRefused: () -> Unit = {},
) : TerminalOutput() {

    private val ssh = newSshClient()
    private var session: Session? = null
    @Volatile
    private var shell: Session.Shell? = null
    private var readerJob: Job? = null
    private val closing = AtomicBoolean(false)

    @Volatile
    private var agentKeys: List<AgentKey> = emptyList()
    @Volatile
    private var agentHost = ""
    @Volatile
    private var agentOpener: AgentChannelOpener? = null
    private val agentJobs = ConcurrentHashMap.newKeySet<Job>()
    private val agentChannels = ConcurrentHashMap.newKeySet<AgentChannel>()

    // Every intermediate SSHClient/DirectConnection connect() built to reach `ssh` through, empty
    // for the common no-jump case. Torn down by disconnect() after `ssh` itself, since those
    // intermediates are still carrying its traffic until that point.
    @Volatile
    private var chainResources: ProxyChainResources = ProxyChainResources(emptyList(), emptyList())

    // Jump-host clients while the chain is still being dialled, before chainResources exists. A
    // disconnect() in that window closes them, which is the only way to stop a hop mid-login.
    private val diallingHops = ConcurrentHashMap.newKeySet<SSHClient>()

    // write()'s dispatch target (see write() below) - a per-connection single-worker view of
    // Dispatchers.IO over a shared one, so ordering is only guaranteed within this connection's own
    // writes and one session's slow write can't head-of-line block another session's.
    private val writeDispatcher = Dispatchers.IO.limitedParallelism(1)

    lateinit var emulator: TerminalEmulator
        private set

    /** Null until [connect] has finished allocating the PTY. */
    val emulatorOrNull: TerminalEmulator?
        get() = if (::emulator.isInitialized) emulator else null

    // Bumped by the reader coroutine on every batch of shell output. The terminal UI collects this
    // to know when to redraw, coalesced to its own frame cadence: see feature/session.
    private val _outputTick = MutableStateFlow(0)
    val outputTick: StateFlow<Int> = _outputTick

    // Optional session log: every byte the reader loop feeds the emulator also goes here, raw. Set
    // via [startLogging], cleared on a write failure ([SessionLogSink] reports that once) or by
    // [closeLogging].
    @Volatile
    private var logSink: SessionLogSink? = null

    private val _isLogging = MutableStateFlow(false)
    val isLogging: StateFlow<Boolean> = _isLogging

    /** [onFailure] fires at most once, the moment a write to [out] fails; logging is off by then. */
    fun startLogging(out: OutputStream, onFailure: () -> Unit) {
        closeLogging()
        logSink = SessionLogSink(out) {
            logSink = null
            _isLogging.value = false
            onFailure()
        }
        _isLogging.value = true
    }

    fun stopLogging() = closeLogging()

    /**
     * Idempotent, and the one place every session-end path routes through: [disconnect] calls it
     * directly for an explicit close, and the reader loop's `finally` calls it again for a drop it
     * detects itself - a clean EOF or an IOException - which never goes through [disconnect] at
     * all (see [SessionManager.handleDisconnected]'s clean-exit branch). A log must not outlive the
     * session it belongs to either way.
     */
    private fun closeLogging() {
        val sink = logSink ?: return
        logSink = null
        _isLogging.value = false
        scope.launch(Dispatchers.IO) { sink.close() }
    }

    // Set once, before emulator construction, by connect()'s cursorStyle parameter. Like scrollback
    // depth, TerminalEmulator only queries this callback at construction (and on reset()), so
    // changing the setting while a session is open has no live effect on it. @Volatile rather than
    // Compose state: sessionClient runs on whatever thread calls into the emulator.
    @Volatile
    private var cursorStyleOverride: Int? = null

    private val sessionClient =
        object : TerminalSessionClient {
            override fun onTerminalCursorStateChange(state: Boolean) {}

            override fun getTerminalCursorStyle(): Int? = cursorStyleOverride

            override fun logError(tag: String, message: String) {
                Log.e(tag, message)
            }

            override fun logWarn(tag: String, message: String) {
                Log.w(tag, message)
            }

            override fun logInfo(tag: String, message: String) {
                Log.i(tag, message)
            }

            override fun logDebug(tag: String, message: String) {
                Log.d(tag, message)
            }

            override fun logVerbose(tag: String, message: String) {
                Log.v(tag, message)
            }
        }

    /**
     * Connect, verify the host key, authenticate, allocate a PTY and start a shell. Suspends until the
     * shell is ready. [hostKeyVerifier] has no default, because there is no accept-all fallback
     * anywhere in this codebase.
     *
     * [cursorStyle] is applied once, here; see [cursorStyleOverride] for why a later settings change
     * leaves an open session alone. [transcriptRows] goes straight to [TerminalEmulator], which quietly
     * clamps it to `[100, 50000]` and reads `null` as 2000, so an invalid value has to be caught in the
     * settings UI to be caught visibly at all.
     *
     * A resilient session gets [RESILIENT_SESSION_BOOTSTRAP] written to the shell's stdin rather than
     * run as a different exec target, which keeps [shell] a Session.Shell with `changeWindowDimensions`
     * - [Session.Command] has no such method. It also puts the line in the scrollback as though typed,
     * so the fallback to a plain shell is visible.
     *
     * [agentKeys] are forwarded to the server only if it accepts the request; a refusal connects
     * without them. The list is copied on entry because the serve loops read it off the UI thread.
     *
     * `open`, with [disconnect]: SessionManagerTest substitutes a fake whose timing it controls.
     * The real thing is tested against an in-JVM server in the `LiveServer*` tests.
     */
    internal open suspend fun connect(
        host: String,
        port: Int,
        username: String,
        authMethod: AuthMethod,
        hostKeyVerifier: HostKeyVerifier,
        cols: Int,
        rows: Int,
        resilientSession: Boolean = false,
        cursorStyle: Int? = null,
        cursorBlink: Boolean = false,
        transcriptRows: Int? = null,
        hops: List<ProxyHop> = emptyList(),
        agentKeys: List<AgentKey> = emptyList(),
    ) {
        cursorStyleOverride = cursorStyle
        withContext(Dispatchers.IO) {
            // Connect + authenticate is shared with RemoteExec's one-shot commands. Everything
            // below (PTY, shell, reader loop) is interactive-only.
            chainResources = try {
                connectChainAndAuthenticate(
                    ssh,
                    hops,
                    host,
                    port,
                    username,
                    authMethod,
                    hostKeyVerifier,
                    signOwner = this@SshConnection,
                    checkOpen = ::ensureOpen,
                    onHopClient = { diallingHops += it },
                ).also { diallingHops.clear() }
            } catch (t: Throwable) {
                // The chain tears down its own hops, but `ssh` is ours: after a rejected password or
                // host key it is still connected, with a live transport and keepalive thread, until
                // Retry or closing the tab got round to disconnect().
                disconnect()
                throw t
            }

            // Everything below runs on an authenticated transport nobody else owns yet. A failure here
            // would otherwise leave it, its shell and any forwarded agent live until Retry or tab close.
            try {
                // A disconnect() that ran while the chain was dialling may have missed the client
                // that finished afterwards; chainResources is set by now, so this teardown reaches it.
                ensureOpen()
                val newSession: Session =
                    if (agentKeys.isEmpty()) {
                        ssh.startSession()
                    } else {
                        AgentForwardingSession(ssh.connection, ssh.remoteCharset).also { it.open() }
                    }
                session = newSession
                newSession.allocatePTY("xterm-256color", cols, rows, 0, 0, emptyMap())
                if (newSession is AgentForwardingSession) offerAgent(newSession, agentKeys.toList(), host)
                val newShell = newSession.startShell()
                shell = newShell
                ensureOpen()

                // On Main like every other TerminalEmulator access. Nothing else touches `emulator`
                // until this returns, so construction alone wouldn't race; keeping it here leaves no
                // exception to remember.
                withContext(Dispatchers.Main) {
                    emulator = TerminalEmulator(
                        this@SshConnection,
                        cols,
                        rows,
                        0,
                        0,
                        transcriptRows,
                        sessionClient
                    )
                    // The engine has no blink timer: this only sets whether the cursor should blink.
                    // SessionsScreen drives the on/off schedule.
                    emulator.setCursorBlinkingEnabled(cursorBlink)
                    val banner = bannerForTerminal(ssh.userAuth.banner).toByteArray(Charsets.UTF_8)
                    emulator.append(banner, banner.size)
                }

                if (resilientSession) {
                    val bootstrap = (RESILIENT_SESSION_BOOTSTRAP + "\n").toByteArray(Charsets.UTF_8)
                    newShell.outputStream.write(bootstrap)
                    newShell.outputStream.flush()
                }

                readerJob = scope.launch(Dispatchers.IO) {
                    val buffer = ByteArray(READ_BUFFER_SIZE)
                    val input = newShell.inputStream
                    try {
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            // withContext suspends until the Main-thread append completes, so reusing
                            // `buffer` next iteration is safe.
                            withContext(Dispatchers.Main) { emulator.append(buffer, read) }
                            logSink?.write(buffer, 0, read)
                            _outputTick.value++
                        }
                        if (!closing.get()) onDisconnected(true)
                    } catch (e: IOException) {
                        Log.i(LOG_TAG, "reader stopped: ${e.message}")
                        if (!closing.get()) onDisconnected(false)
                    } finally {
                        // Every path the reader loop can leave by - clean EOF, a socket IOException, or
                        // being cancelled out from under a blocked read by disconnect() - funnels
                        // through here, so this is the one place logging is guaranteed to stop with the
                        // session, not just on an explicit disconnect().
                        closeLogging()
                        endAgentForwarding()
                        // The shell is gone, so nothing uses the transport or the jump hosts any
                        // more; the emulator and its screen stay for the user to read.
                        releaseTransport()
                    }
                }
            } catch (t: Throwable) {
                disconnect()
                throw t
            }
        }
    }

    // The opener is attached before the request so a channel the server opens straight after
    // accepting cannot arrive unhandled. `closing` is rechecked after attaching because a
    // disconnect() that ran before agentOpener was set had nothing to forget.
    private fun offerAgent(forwarding: AgentForwardingSession, keys: List<AgentKey>, host: String) {
        agentKeys = keys.map { it.boundTo(this, host) }
        agentHost = host
        val opener = AgentChannelOpener(ssh.connection, ::serveAgentChannel)
        agentOpener = opener
        ssh.connection.attach(opener)
        if (closing.get()) {
            endAgentForwarding()
            throw IOException("Connection closed while connecting")
        }
        try {
            forwarding.requestAgentForwarding()
        } catch (e: ConnectionException) {
            Log.i(LOG_TAG, "agent forwarding refused: ${e.message}")
            endAgentForwarding()
            onAgentForwardingRefused()
        }
    }

    // Throwing makes AgentChannelOpener send an open failure, which is how a channel arriving after
    // teardown is turned away.
    private fun serveAgentChannel(channel: AgentChannel) {
        agentChannels.add(channel)
        if (agentOpener == null || closing.get()) {
            agentChannels.remove(channel)
            throw IOException("agent forwarding has ended")
        }
        val keys = agentKeys
        // ponytail: no read timeout, so a channel the server opens and never writes to holds one IO
        // thread until disconnect; MAX_AGENT_CHANNELS bounds that. sshj's channelReadTimeoutMs is
        // per SSHClient and would time out the idle shell too, so the upgrade is a per-channel
        // watchdog that closes the channel.
        val job = scope.launch(Dispatchers.IO) {
            try {
                serveAgent(channel.inputStream, channel.outputStream, keys, ssh.transport.config, ::confirmAgentSignature)
            } finally {
                agentChannels.remove(channel)
                // After teardown, endAgentForwarding() has already queued this channel's close.
                if (!closing.get()) runCatching { channel.close() }
            }
        }
        agentJobs.add(job)
        job.invokeOnCompletion { agentJobs.remove(job) }
    }

    private fun confirmAgentSignature(key: AgentKey): SignRefusal? {
        val approval = key.signApproval ?: return null
        if (agentKeys.isEmpty()) return SignRefusal.CANCELLED
        return approval.gate.confirm(
            this,
            SignPrompt(
                "$agentHost wants to use ${key.label}",
                "Forwarded SSH agent",
                "A program on that host asked to sign. This could log in somewhere else or sign data such as a git commit. Approve only if you just ran ssh or git there.",
                "Refuse",
            ),
        )
    }

    // Forget before cancelling, or a channel can arrive mid-teardown and start a loop nothing will
    // cancel. Cancelling a job cannot interrupt a loop blocked in a channel read, and on the refusal
    // path the transport stays up, so the serve loops are ended here rather than by its teardown.
    // Closing the input stream is a local EOF that frees the read at once; channel.close() alone
    // waits for the peer's reply, which a hostile server can withhold. If the server then sends more
    // on that channel, sshj fails the transport: harmless at teardown, and on the refusal path only a
    // server that opened a channel before refusing can trigger it, ending its own session.
    private fun endAgentForwarding() {
        agentOpener?.let { runCatching { ssh.connection.forget(it) } }
        agentOpener = null
        val gate = agentKeys.firstNotNullOfOrNull { it.signApproval }?.gate
        val securityKeyGate = agentKeys.firstNotNullOfOrNull { it.securityKey }?.gate
        agentKeys = emptyList()
        gate?.cancel(this)
        securityKeyGate?.cancel(this)
        agentJobs.forEach { it.cancel() }
        agentChannels.toList().also { agentChannels.clear() }.forEach { channel ->
            runCatching { channel.inputStream.close() }
            scope.launch(Dispatchers.IO) { runCatching { channel.close() } }
        }
    }

    // TerminalOutput.write is called synchronously from UI-thread callbacks but is a plain void
    // method, so the socket write is dispatched here instead of blocking the caller and throwing
    // NetworkOnMainThreadException.
    //
    // writeDispatcher and not bare Dispatchers.IO, because the IO pool gives no FIFO guarantee across
    // independently launched coroutines: two keystrokes a moment apart could write out of order.
    // write() is always called from Main, so calls enqueue in order, and limitedParallelism(1) runs
    // one at a time.
    override fun write(data: ByteArray, offset: Int, count: Int) {
        val copy = data.copyOfRange(offset, offset + count)
        scope.launch(writeDispatcher) {
            val out = shell?.outputStream ?: run {
                Log.w(LOG_TAG, "write dropped: shell not open (${copy.size} bytes)")
                return@launch
            }
            try {
                out.write(copy)
                out.flush()
            } catch (e: IOException) {
                Log.w(LOG_TAG, "write failed: ${e.message}")
            }
        }
    }

    override fun titleChanged(oldTitle: String?, newTitle: String?) {}

    // Two callers: TerminalEmulator for an OSC 52 request from the remote app (tmux's
    // `set-clipboard`), and the selection overlay's Copy action. One clipboard write between them.
    override fun onCopyTextToClipboard(text: String?) {
        if (text.isNullOrEmpty()) return
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("terminal", text))
    }

    // Only the overlay's Paste action calls this; no OSC sequence triggers it from the remote side.
    // The clipboard read lives here so there is one place that knows how to read it, mirroring
    // onCopyTextToClipboard. emulator.paste() goes down the same write path as typed input.
    override fun onPasteTextFromClipboard() {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(context)?.toString() ?: return
        if (text.isNotEmpty() && ::emulator.isInitialized) emulator.paste(text)
    }

    // A plain SharedPreferences read, so no dispatcher hop despite running on Main.
    override fun onBell() {
        when (BellPreferences.get(context)) {
            BellMode.SILENT -> {}
            BellMode.VIBRATE -> vibrateForBell()
            BellMode.NOTIFY -> notifyForBell()
        }
    }

    private fun vibrateForBell() {
        val vibrator =
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        vibrator.vibrate(
            VibrationEffect.createOneShot(
                BELL_VIBRATION_MS,
                VibrationEffect.DEFAULT_AMPLITUDE
            )
        )
    }

    // The one call needing POST_NOTIFICATIONS, which MainActivity requests up front. Denied,
    // notify() still doesn't throw on API 33+; it just shows nothing.
    private fun notifyForBell() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(BELL_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                BELL_CHANNEL_ID,
                "Terminal bell",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            channel.description = "Alerts when a connected session rings the terminal bell."
            manager.createNotificationChannel(channel)
        }
        val notification =
            NotificationCompat.Builder(context, BELL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_caret)
                .setContentTitle("Terminal bell")
                .setContentText("A connected session rang the bell.")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        manager.notify(BELL_NOTIFICATION_ID, notification)
    }

    // An OSC colour change is already visible without anything here: that sequence only arrives as
    // part of a read() the reader loop already ticks for.
    override fun onColorsChanged() {}

    suspend fun resize(cols: Int, rows: Int, cellWidthPixels: Int, cellHeightPixels: Int) {
        if (!::emulator.isInitialized) return
        if (cols == emulator.mColumns && rows == emulator.mRows) return
        // resize() throws below 2x2, and a fold transition can transiently measure a near-zero
        // pane.
        if (cols < 2 || rows < 2) return
        // emulator.resize() mutates TerminalBuffer and must stay on Main. changeWindowDimensions()
        // is a blocking socket write and must not be, or it throws NetworkOnMainThreadException.
        withContext(Dispatchers.Main) {
            emulator.resize(cols, rows, cellWidthPixels, cellHeightPixels)
        }
        // TerminalEmulator wants per-cell pixel size for CSI window-report replies; sshj wants the
        // total, which servers generally ignore in favour of cols/rows. Matching allocatePTY's 0,
        // 0.
        try {
            withContext(Dispatchers.IO) {
                shell?.changeWindowDimensions(cols, rows, 0, 0)
            }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "changeWindowDimensions failed: ${e.message}")
        }
    }

    /**
     * [closing] is set first so the reader loop's own exit, EOF or IOException provoked by the teardown
     * below, doesn't turn around and report itself as a surprise disconnect.
     *
     * Callers reach this from a Compose onClick on the main thread and must not block, and the teardown
     * is blocking socket I/O, so the work goes to `Dispatchers.IO` like [write]'s. Without that,
     * `ssh.disconnect()` throws `NetworkOnMainThreadException`, [runCatching] swallows it, and the
     * socket is never closed: the app drops the session from its UI while the server keeps the TCP
     * connection and its shell alive indefinitely.
     */
    open fun disconnect() {
        closing.set(true)
        readerJob?.cancel()
        endAgentForwarding()
        // Eager, for a prompt "Stop logging"-on-close; the reader loop's own `finally` closes it
        // too (idempotent) for the case a blocked read doesn't unblock until ssh.disconnect() below
        // actually tears down the socket.
        closeLogging()
        scope.launch(Dispatchers.IO) { releaseTransport() }
    }

    private fun ensureOpen() {
        if (closing.get()) throw IOException("Connection closed while connecting")
    }

    /** Idempotent, blocking teardown of everything below the emulator. */
    private fun releaseTransport() {
        // Nulled before closing, not after, so a write racing this sees the logged null branch in
        // write() for the whole window rather than an IOException on a stream being torn down.
        val s = shell
        shell = null
        runCatching { s?.close() }
        runCatching { session?.close() }
        runCatching { ssh.disconnect() }
        // After `ssh` itself, per ProxyChainResources.disconnect's ordering. A no-op with no hops.
        runCatching { chainResources.disconnect() }
        diallingHops.toList().forEach { runCatching { it.disconnect() } }
    }

}

// A banner is a notice the server sends before login, so it gets no say over the terminal:
// without the filter it could set the title or write the clipboard through OSC 52.
internal fun bannerForTerminal(banner: String): String {
    val text = banner.replace("\r\n", "\n").replace('\r', '\n')
        .filter { it == '\n' || it == '\t' || !it.isISOControl() }
    if (text.isBlank()) return ""
    return text.removeSuffix("\n").replace("\n", "\r\n") + "\r\n"
}
