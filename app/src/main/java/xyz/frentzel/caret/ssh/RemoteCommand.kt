package xyz.frentzel.caret.ssh

import android.util.Log
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import xyz.frentzel.caret.ssh.port.SshStreams

/** The user's own processes: number, parent, age and command line. POSIX names, so Linux, macOS and the BSDs. */
internal const val LIST_PROCESSES = "ps xww -o pid=,ppid=,etime=,args="

private const val LOOKUP_TIMEOUT_MS = 2_000L
private const val MAX_LISTING_BYTES = 256 * 1024
private const val MAX_GIT_BYTES = 1024 * 1024
private const val MAX_SHOWN = 3
private const val MAX_COMMAND_CHARS = 300

/** A program asks for its Signature soon after it starts; an older one is some other Session. */
private const val MAX_AGE_SECONDS = 120L
private const val TOGETHER_SECONDS = 5L

/**
 * What runs on the Host while it waits for a Signature: the [process] that asked its agent, and the
 * [command] that started it, if that wasn't a plain shell. The Host's word, and cleaned for display.
 * [gitFile] is where Git put what it wants signed.
 */
internal data class RemoteCommand(val command: String?, val process: String, val gitFile: String? = null) {
    val shown: String get() = command ?: process
}

/**
 * Finds the command behind an agent request, by listing the user's processes over the Session's own
 * connection. The agent protocol doesn't carry it. Not tried again after a failure: a Host that runs
 * something else instead (a forced command) would run it each time.
 */
internal class RemoteCommands(private val scope: CoroutineScope, private val exec: (String) -> SshStreams) {
    @Volatile private var failed = false
    @Volatile private var contentFailed = false

    /** Blocks for at most two seconds. Empty if unknown, several if it could be any of them. */
    fun find(request: AgentRequest): List<RemoteCommand> {
        if (failed) return emptyList()
        val listing = list()
        if (listing == null) failed = true
        return listing?.let { commandsBehind(request, it) }.orEmpty()
    }

    /**
     * The commit or tag [request] signs, read from the file Git made for it, which one of [found] names.
     * Null unless its hash is the one to be signed, so whatever the Host answers can't be wrong, only
     * missing. Blocks for at most two seconds more.
     */
    fun gitContent(request: AgentRequest.Signed, found: List<RemoteCommand>): GitContent? {
        val digest = request.digest?.takeIf { request.purpose == "git" } ?: return null
        val files = found.mapNotNull { it.gitFile }.distinct().take(MAX_SHOWN)
        if (files.isEmpty() || contentFailed) return null
        for (file in files) {
            val content = read("cat $file", MAX_GIT_BYTES)
            if (content == null) {
                contentFailed = true
                return null
            }
            if (digest.matches(content)) return GitContent.parse(content)
        }
        return null
    }

    private fun list(): List<RemoteProcess>? =
        read(LIST_PROCESSES, MAX_LISTING_BYTES)?.let { parseProcesses(it.toString(Charsets.UTF_8)) }?.ifEmpty { null }

    /** What [command] prints. Null if it failed, printed more than [limit], or took over two seconds. */
    private fun read(command: String, limit: Int): ByteArray? {
        val channel = AtomicReference<SshStreams?>()
        val late = AtomicBoolean(false)
        val reading = scope.async(Dispatchers.IO) {
            runCatching {
                val opened = exec(command).also(channel::set)
                try {
                    if (late.get()) throw IOException("opened too late")
                    readAll(opened.input, limit)
                } finally {
                    close(opened)
                }
            }.onFailure { Log.i("RemoteCommand", "no answer: ${it.message}") }.getOrNull()
        }
        val printed = runCatching { runBlocking { withTimeoutOrNull(LOOKUP_TIMEOUT_MS) { reading.await() } } }.getOrNull()
        // A local end of file frees a reader the Host keeps waiting.
        if (printed == null) {
            late.set(true)
            channel.get()?.let { runCatching { it.input.close() } }
        }
        return printed
    }

    /** Elsewhere: it can wait for the Host's reply, which the user must not. */
    private fun close(channel: SshStreams) {
        scope.launch(Dispatchers.IO) { runCatching { channel.close() } }
    }

    // One cut short is worth nothing: the very process that asked could be missing.
    private fun readAll(input: InputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return out.toByteArray()
            out.write(buffer, 0, read)
            if (out.size() > limit) throw IOException("answer too long")
        }
    }
}

internal class RemoteProcess(val pid: Long, val parent: Long, val ageSeconds: Long, val args: String) {
    /** `/usr/bin/git` and `-bash` as `git` and `bash`; "sshd-session: user" as `sshd-session`. */
    val name: String = args.substringBefore(' ').substringAfterLast('/').removePrefix("-").removeSuffix(":")
}

private val PROCESS_LINE = Regex("""\s*(\d{1,10})\s+(\d{1,10})\s+(?:(\d{1,6})-)?(?:(\d{1,2}):)?(\d{1,2}):(\d{1,2})\s+(\S.*)""")

/** Lines in any other form are skipped: a shell's startup file may print something first. */
internal fun parseProcesses(listing: String): List<RemoteProcess> = listing.split('\n').mapNotNull { line ->
    val (pid, parent, days, hours, minutes, seconds, args) = PROCESS_LINE.matchEntire(line.trimEnd('\r'))?.destructured ?: return@mapNotNull null
    fun n(text: String) = text.toLongOrNull() ?: 0
    RemoteProcess(n(pid), n(parent), ((n(days) * 24 + n(hours)) * 60 + n(minutes)) * 60 + n(seconds), args)
}

private val SHELLS = setOf("sh", "bash", "dash", "ash", "zsh", "fish", "ksh", "mksh", "csh", "tcsh", "busybox")
private val SESSION_PROGRAMS = setOf("sshd", "sshd-session", "tmux", "screen", "systemd", "init", "launchd", "login")

internal fun commandsBehind(request: AgentRequest, processes: List<RemoteProcess>): List<RemoteCommand> {
    val programs = when (request) {
        is AgentRequest.Login -> setOf("ssh")
        is AgentRequest.Signed -> setOf("ssh-keygen")
        AgentRequest.Unidentified -> setOf("ssh", "ssh-keygen", "ssh-add")
    }
    // A shared background connection calls itself "ssh:", then its socket: not one of these.
    val asking = processes.filter { it.args.substringBefore(' ').substringAfterLast('/') in programs && it.ageSeconds <= MAX_AGE_SECONDS }
    val newest = asking.minOfOrNull { it.ageSeconds } ?: return emptyList()
    val byPid = processes.associateBy { it.pid }
    return asking.filter { it.ageSeconds <= newest + TOGETHER_SECONDS }
        .sortedWith(compareBy({ it.ageSeconds }, { -it.pid }))
        .map { RemoteCommand(startedBy(it, byPid)?.let { p -> shownText(p.args) }, shownText(it.args), gitFileIn(it.args)) }
        .distinct()
}

// Git's name for it, last on ssh-keygen's command line. It goes into a command for the Host's shell,
// so only characters that mean nothing there.
private val GIT_FILE = Regex("""\s(/[A-Za-z0-9._/+@-]{0,200}/\.git_signing_buffer_tmp[A-Za-z0-9]{6})$""")

private fun gitFileIn(args: String): String? = GIT_FILE.find(args)?.groupValues?.get(1)

private val RemoteProcess.isGit get() = name == "git" || name.startsWith("git-")

/** The program that started [process]: past a shell git put between them, and up to the git the user typed. */
private fun startedBy(process: RemoteProcess, byPid: Map<Long, RemoteProcess>): RemoteProcess? {
    fun parentOf(p: RemoteProcess) = byPid[p.parent]?.takeIf { it.pid != p.pid }
    var starter = parentOf(process) ?: return null
    if (starter.name in SHELLS) {
        parentOf(starter)?.takeIf { it.isGit }?.let { starter = it }
    }
    // `git pull` runs `git fetch`. Bounded, as the Host could send a loop.
    repeat(8) { if (starter.isGit) parentOf(starter)?.takeIf { it.isGit }?.let { starter = it } }
    return starter.takeUnless { it.name in SESSION_PROGRAMS || it.name in SHELLS && !it.runsScript }
}

/** `bash deploy.sh`, but not `bash`, `-bash` or `bash -c "..."`. */
private val RemoteProcess.runsScript: Boolean
    get() = args.split(' ').getOrNull(1)?.let { it.isNotEmpty() && !it.startsWith("-") } == true

/** [text] on one line, with nothing that hides, reorders or draws over its neighbours, and its middle cut out if long. */
internal fun shownText(text: String): String {
    val clean = StringBuilder()
    var i = 0
    while (i < text.length) {
        val c = text.codePointAt(i)
        clean.appendCodePoint(if (isShowable(c)) c else '?'.code)
        i += Character.charCount(c)
    }
    val line = clean.replace(Regex("\\s+"), " ").trim()
    if (line.length <= MAX_COMMAND_CHARS) return line
    val head = line.take(MAX_COMMAND_CHARS * 2 / 3).trimEnd { it.isHighSurrogate() }
    val tail = line.takeLast(MAX_COMMAND_CHARS / 3 - 3).trimStart { it.isLowSurrogate() }
    return "$head … $tail"
}

private fun isShowable(c: Int): Boolean = when (Character.getType(c).toByte()) {
    Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
    Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
    -> false
    else -> Character.getDirectionality(c) !in setOf(
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC,
    )
}

/** The prompt's lines for [found], marked as [host]'s word. [withProcess]: also the process a command started. */
internal fun commandLines(found: List<RemoteCommand>, host: String, withProcess: Boolean = false): List<String> = when (found.size) {
    0 -> listOf("Command: unknown")
    1 -> found.single().let { listOfNotNull("Command, as reported by $host:", it.shown, it.process.takeIf { p -> withProcess && p != it.shown }) }
    else -> listOf("Command, one of ${found.size} reported by $host:") + found.take(MAX_SHOWN).map { "- ${it.shown}" }
}
