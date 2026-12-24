package xyz.frentzel.caret.ssh

import android.content.Context
import android.util.Log
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.HostKeyCheck
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.ssh.port.PtySpec
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.port.SshClient
import xyz.frentzel.caret.ssh.port.SshShell
import xyz.frentzel.caret.terminal.ImageSequenceFilter
import xyz.frentzel.caret.terminal.clipboardText
import xyz.frentzel.caret.terminal.copyToClipboard

private const val LOG_TAG = "SshConnection"
// Each read is one hop to the main thread, so a large `cat` at 4 KB made 1,900 of them for 8 MB;
// this makes 240 and takes a quarter less time (measured on the JVM, 2026-12-24).
private const val READ_BUFFER_SIZE = 32 * 1024

/** See `SshConnection.onBell`. */

/**
 * One SSH connection driving one [TerminalEmulator]. Owns the client and its shell plus the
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
 * the keepalive giving up (no reply to SshTimings.keepAliveMaxMissed keepalives in a row). It is
 * suppressed when [disconnect] came first.
 */
open class SshConnection(
    private val scope: CoroutineScope,
    private val context: Context,
    private val backend: SshBackend,
    private val onDisconnected: (clean: Boolean) -> Unit = {},
    onAgentForwardingRefused: () -> Unit = {},
    /** Whether a program on the server may set the Clipboard now (OSC 52). */
    private val mayWriteClipboard: () -> Boolean = { true },
) : TerminalOutput() {

    // Made by connect(), which knows the server's CryptoPolicy. One per SshConnection: a reconnect
    // builds a new SshConnection.
    @Volatile
    private var client: SshClient? = null

    /** What the target's key exchange settled on, once connected; see [SshClient.negotiated]. */
    val negotiated: Negotiated? get() = client?.negotiated
    @Volatile
    private var shell: SshShell? = null
    private var readerJob: Job? = null
    private val closing = AtomicBoolean(false)

    private val agent = SessionAgent(this, scope, onAgentForwardingRefused)

    // Every intermediate client and tunnel connect() built to reach `ssh` through, empty
    // for the common no-jump case. Torn down by disconnect() after `ssh` itself, since those
    // intermediates are still carrying its traffic until that point.
    @Volatile
    private var chainResources: ProxyChainResources = ProxyChainResources(emptyList(), emptyList())

    // Jump-host clients while the chain is still being dialled, before chainResources exists. A
    // disconnect() in that window closes them, which is the only way to stop a hop mid-login.
    private val diallingHops = ConcurrentHashMap.newKeySet<SshClient>()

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

    // The TerminalSession-typed callbacks belong to Termux's local-shell session, which Caret
    // never creates: the engine is driven from the SSH channel, and its output callbacks (bell,
    // clipboard, title) arrive through TerminalOutput instead.
    private val sessionClient =
        object : TerminalSessionClient {
            override fun onTextChanged(changedSession: TerminalSession) {}

            override fun onTitleChanged(changedSession: TerminalSession) {}

            override fun onSessionFinished(finishedSession: TerminalSession) {}

            override fun onCopyTextToClipboard(session: TerminalSession, text: String?) {}

            override fun onPasteTextFromClipboard(session: TerminalSession?) {}

            override fun onBell(session: TerminalSession) {}

            override fun onColorsChanged(session: TerminalSession) {}

            override fun setTerminalShellPid(session: TerminalSession, pid: Int) {}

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

            override fun logStackTraceWithMessage(tag: String, message: String?, e: Exception?) {
                Log.e(tag, message, e)
            }

            override fun logStackTrace(tag: String, e: Exception?) {
                Log.e(tag, "", e)
            }

            override fun hasLogLevelDebug(): Boolean = false

            override fun hasLogLevelVerbose(): Boolean = false
        }

    /**
     * Connect, verify the host key, authenticate, allocate a PTY and start a shell. Suspends until the
     * shell is ready. [hostKeyVerifier] has no default, because there is no accept-all fallback
     * anywhere in this codebase.
     *
     * [cellWidthPx] and [cellHeightPx] are the measured cell size, which the engine reports to
     * programs that ask for the terminal's size in pixels (CSI 14t, 16t).
     *
     * [cursorStyle] is applied once, here; see [cursorStyleOverride] for why a later settings change
     * leaves an open session alone. [transcriptRows] goes straight to [TerminalEmulator], which quietly
     * clamps it to `[100, 50000]` and reads `null` as 2000, so an invalid value has to be caught in the
     * settings UI to be caught visibly at all.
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
        hostKeyVerifier: HostKeyCheck,
        cols: Int,
        rows: Int,
        cellWidthPx: Int = 0,
        cellHeightPx: Int = 0,
        cursorStyle: Int? = null,
        cursorBlink: Boolean = false,
        transcriptRows: Int? = null,
        hops: List<ProxyHop> = emptyList(),
        agentKeys: List<AgentKey> = emptyList(),
        policy: CryptoPolicy = CryptoPolicy.MODERN,
    ) {
        cursorStyleOverride = cursorStyle
        val tracer = ConnectTracer()
        val ssh = backend.newClient(policy = policy).also { client = it }
        withContext(Dispatchers.IO) {
            // Connect + authenticate is shared with RemoteExec's one-shot commands. Everything
            // below (PTY, shell, reader loop) is interactive-only.
            chainResources = try {
                connectChainAndAuthenticate(
                    backend,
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
                    tracer = tracer,
                ).also { diallingHops.clear() }
            } catch (t: Throwable) {
                tracer.fail(t)
                connectTrace = tracer.snapshot()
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
                val agentHandler = if (agentKeys.isEmpty()) null else agent.handlerFor(agentKeys.toList(), host)
                val newShell = ssh.openShell(PtySpec("xterm-256color", cols, rows), agentHandler)
                tracer.done(ConnectStep.SHELL)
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
                        cellWidthPx,
                        cellHeightPx,
                        transcriptRows,
                        sessionClient
                    )
                    // The engine has no blink timer: this only sets whether the cursor should blink.
                    // SessionsScreen drives the on/off schedule.
                    emulator.setCursorBlinkingEnabled(cursorBlink)
                    val banner = bannerForTerminal(ssh.banner).toByteArray(Charsets.UTF_8)
                    emulator.append(banner, banner.size)
                }

                readerJob = scope.launch(Dispatchers.IO) {
                    val buffer = ByteArray(READ_BUFFER_SIZE)
                    // Images never reach the engine: see ImageSequenceFilter. The log keeps the raw
                    // bytes, since it records what the server sent.
                    val imageFilter = ImageSequenceFilter()
                    val filtered = ByteArray(imageFilter.maxOutput(READ_BUFFER_SIZE))
                    val input = newShell.input
                    try {
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            val kept = imageFilter.filter(buffer, read, filtered)
                            // withContext suspends until the Main-thread append completes, so reusing
                            // `filtered` next iteration is safe.
                            if (kept > 0) withContext(Dispatchers.Main) { appendToEmulator(filtered, kept) }
                            logSink?.write(buffer, 0, read)
                            _outputTick.value++
                        }
                        if (!closing.get()) onDisconnected(true)
                    } catch (e: IOException) {
                        Log.i(LOG_TAG, "reader stopped: ${e.message}")
                        if (!closing.get()) onDisconnected(false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The server's output drives the engine, so an engine bug it triggers lands
                        // here. Escaping would kill the process and every session with it; this ends
                        // only this session, as a drop, so it reconnects with a fresh screen.
                        Log.e(LOG_TAG, "reader failed", e)
                        if (!closing.get()) onDisconnected(false)
                    } finally {
                        // Every path the reader loop can leave by - clean EOF, a socket IOException, or
                        // being cancelled out from under a blocked read by disconnect() - funnels
                        // through here, so this is the one place logging is guaranteed to stop with the
                        // session, not just on an explicit disconnect().
                        closeLogging()
                        agent.end()
                        // The shell is gone, so nothing uses the transport or the jump hosts any
                        // more; the emulator and its screen stay for the user to read.
                        releaseTransport()
                    }
                }
            } catch (t: Throwable) {
                tracer.fail(t)
                connectTrace = tracer.snapshot()
                disconnect()
                throw t
            }
            connectTrace = tracer.snapshot()
        }
    }

    /** How far the last [connect] got, step by step: shown when it failed. */
    @Volatile
    var connectTrace: ConnectTrace? = null
        private set

    /** One batch of shell output into the engine, on Main. `open` so a test can make it fail. */
    internal open fun appendToEmulator(data: ByteArray, length: Int) {
        emulator.append(data, length)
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
            val out = shell?.output ?: run {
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

    // OSC 52: a program on the server setting the Clipboard, as tmux's `set-clipboard` does. Runs on
    // Main, with the rest of the engine. The engine bounds the text (its OSC argument limit, 16 KB).
    override fun onCopyTextToClipboard(text: String?) {
        if (text != null && mayWriteClipboard()) copyToClipboard(context, text)
    }

    // Only the user's own Paste calls this; no OSC sequence triggers it from the remote side.
    // emulator.paste() goes down the same write path as typed input.
    override fun onPasteTextFromClipboard() {
        val text = clipboardText(context) ?: return
        if (::emulator.isInitialized) emulator.paste(text)
    }

    private val bell = SessionBell(context)

    override fun onBell() = bell.ring()

    // An OSC colour change is already visible without anything here: that sequence only arrives as
    // part of a read() the reader loop already ticks for.
    override fun onColorsChanged() {}

    suspend fun resize(cols: Int, rows: Int, cellWidthPixels: Int, cellHeightPixels: Int) {
        if (!::emulator.isInitialized) return
        // resize() throws below 2x2, and a fold transition can transiently measure a near-zero
        // pane.
        if (cols < 2 || rows < 2) return
        // On Main, like every emulator access: SessionManager calls this from a background thread.
        // The cell size counts too: a font-size change can keep the grid and change the pixels, and
        // the engine answers CSI 14t/16t pixel queries from it. The shell's resize is a blocking
        // socket write and must not run on Main, or it throws NetworkOnMainThreadException.
        val changed = withContext(Dispatchers.Main) {
            val unchanged = cols == emulator.mColumns && rows == emulator.mRows &&
                cellWidthPixels == emulator.cellWidthPixels && cellHeightPixels == emulator.cellHeightPixels
            if (!unchanged) emulator.resize(cols, rows, cellWidthPixels, cellHeightPixels)
            !unchanged
        }
        if (!changed) return
        // TerminalEmulator wants the cell size in pixels for CSI window reports; servers go by cols
        // and rows, so the shell gets only those.
        try {
            withContext(Dispatchers.IO) {
                shell?.resize(cols, rows)
            }
        } catch (e: IOException) {
            Log.w(LOG_TAG, "resize failed: ${e.message}")
        }
    }

    /** Whether the server still answers; see [SshClient.probe]. False once disconnected. */
    internal open suspend fun probe(timeoutMs: Long): Boolean =
        if (closing.get()) false else withContext(Dispatchers.IO) { client?.probe(timeoutMs) ?: false }

    /**
     * [closing] is set first so the reader loop's own exit, EOF or IOException provoked by the teardown
     * below, doesn't turn around and report itself as a surprise disconnect.
     *
     * Callers reach this from a Compose onClick on the main thread and must not block, and the teardown
     * is blocking socket I/O, so the work goes to `Dispatchers.IO` like [write]'s. Without that,
     * `ssh.close()` throws `NetworkOnMainThreadException`, [runCatching] swallows it, and the
     * socket is never closed: the app drops the session from its UI while the server keeps the TCP
     * connection and its shell alive indefinitely.
     */
    open fun disconnect() {
        closing.set(true)
        readerJob?.cancel()
        agent.end()
        // Eager, for a prompt "Stop logging"-on-close; the reader loop's own `finally` closes it
        // too (idempotent) for the case a blocked read doesn't unblock until ssh.close() below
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
        runCatching { client?.close() }
        // After `ssh` itself, per ProxyChainResources.disconnect's ordering. A no-op with no hops.
        runCatching { chainResources.disconnect() }
        diallingHops.toList().forEach { runCatching { it.close() } }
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
