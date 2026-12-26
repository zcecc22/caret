package xyz.frentzel.caret.ssh

import java.io.Closeable
import java.io.IOException
import java.util.Timer
import kotlin.concurrent.schedule
import xyz.frentzel.caret.ssh.port.SshAuthFailed
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.port.SshClient

private const val COMMAND_TIMEOUT_MS = 30_000L
private const val MAX_ANSWER_BYTES = 256 * 1024
private const val PROBE_TIMEOUT_MS = 5_000L

private const val INSTALLED = "caret-installed "
private const val INSTALLED_FIRST = "caret-installed-first "
private const val UNCHANGED = "caret-unchanged"
private const val RESTORED = "caret-restored"
private const val WORKS = "caret-works"
private const val KEYS_IN = "caret-keys "
private const val NO_KEYS_IN = "caret-no-keys "
private const val END = "caret-end"

internal sealed interface KeyInstallResult {
    /** The Keys are in [path], and a new login worked and ran a command; [withKey] if it was one with a Key, not a Password. */
    data class Installed(val path: String, val withKey: Boolean) : KeyInstallResult

    /** [message] says what state the server is in, and why. */
    data class Failed(val message: String) : KeyInstallResult
}

internal sealed interface KeyCheckResult {
    /**
     * The [keys] in the file at [path], [raw] as it was (see [KeyEdit]); null if there is no file. Its connection stays
     * open for the replacement, so that needs one login less, until [close].
     */
    class Found internal constructor(val path: String, internal val raw: String?, private var login: Closeable?) : KeyCheckResult, Closeable {
        val keys = CurrentKeys(raw.orEmpty().fromRaw())

        /** The connection, once: whoever takes it closes it. */
        @Synchronized
        internal fun takeLogin(): Closeable? = login.also { login = null }

        override fun close() {
            takeLogin()?.close()
        }
    }

    data class Failed(val message: String) : KeyCheckResult
}

/**
 * Replaces the `authorized_keys` of a server's user. The connection that did it stays open until a
 * second login has worked and run a command: a Key can be let in with options that leave it no Shell.
 * If that fails, for whatever reason, it puts the old file back. So a wrong Key, a file the server
 * doesn't read, or a dropped network can't lock the user out.
 */
internal class KeyInstaller(
    private val backend: SshBackend,
    private val keyboardInteractiveGate: KeyboardInteractiveGate,
    private val hostVerificationGate: HostVerificationGate,
    private val signatureLog: SignatureLog,
    /** One per login, for the server shown under this name. */
    private val verifierFor: (label: String) -> TofuKnownHostsVerifier,
) {
    /** Blocks. Reads the server's file and changes nothing. */
    fun check(spec: ConnectionSpec): KeyCheckResult {
        val login = try {
            Login(spec, spec.authMethod)
        } catch (e: Exception) {
            return KeyCheckResult.Failed("Not checked. ${e.message}")
        }
        val found = try {
            read(login)
        } catch (e: IOException) {
            login.close()
            return KeyCheckResult.Failed("Not checked. ${e.message}")
        }
        return KeyCheckResult.Found(found.first, found.second, login)
    }

    /**
     * Blocks. [raw] is the whole new file, as [KeyEdit.applyTo] makes it. [seen] is what the user agreed to replace: if the server's file is another by now, it
     * stays. [newLogin] is what the second login uses, if not the server's own.
     */
    fun install(spec: ConnectionSpec, raw: String, newLogin: AuthMethod? = null, seen: KeyCheckResult.Found? = null): KeyInstallResult {
        val first = try {
            seen?.reusable() ?: signIn(spec, newLogin.takeIf { seen != null })
        } catch (e: Exception) {
            return KeyInstallResult.Failed("Not changed. ${e.message}")
        }
        return first.use {
            if (seen != null) {
                val now = try {
                    read(it)
                } catch (e: IOException) {
                    return KeyInstallResult.Failed("Not changed. ${e.message}")
                }
                // Already the new Keys: another saved server for the same account got them first.
                if (now != seen.path to seen.raw && now != seen.path to raw) {
                    return KeyInstallResult.Failed("Not changed. The File on the server is no longer the one you checked. Check it again.")
                }
            }
            replaceAndCheck(it, spec, raw, newLogin ?: spec.authMethod)
        }
    }

    /**
     * With the saved login, or else with [newLogin]: another saved server for the same account may have
     * replaced the Key this one still has.
     */
    private fun signIn(spec: ConnectionSpec, newLogin: AuthMethod?): Login = try {
        Login(spec, spec.authMethod)
    } catch (e: IOException) {
        if (newLogin == null || e.cause !is SshAuthFailed) throw e
        runCatching { Login(spec, newLogin) }.getOrElse { throw e }
    }

    /** The connection of the check, unless it died while the user was reading. */
    private fun KeyCheckResult.Found.reusable(): Login? {
        val login = takeLogin() as? Login ?: return null
        if (login.client.probe(PROBE_TIMEOUT_MS)) return login
        login.close()
        return null
    }

    /** The file's path, and what is in it, or null without one. Throws with a message for the user. */
    private fun read(login: Login): Pair<String, String?> {
        val answer = try {
            login.client.runRaw(readCommand(login.dropbear))
        } catch (e: Exception) {
            throw IOException("The server didn't show its Keys.", e)
        }
        // The first such line is the command's, the last end too: what is between is the server's file, whatever it holds.
        val start = Regex("(?:^|\n)($KEYS_IN|$NO_KEYS_IN)([^\n]*)\n").find(answer)
        val end = answer.lastIndexOf("\n$END\n")
        if (start == null || end < start.range.last) {
            val reason = shownText((if (start == null) answer else answer.substring(start.range.last + 1)).fromRaw())
            throw IOException(if (reason.isEmpty()) "The server didn't show its Keys." else "The server said: $reason")
        }
        val text = answer.substring(start.range.last + 1, maxOf(end, start.range.last + 1))
        return shownText(start.groupValues[2].fromRaw()) to text.takeIf { start.groupValues[1] == KEYS_IN }
    }

    private fun replaceAndCheck(first: Login, spec: ConnectionSpec, raw: String, login: AuthMethod): KeyInstallResult {
        val dropbear = first.dropbear
        val content = raw.toByteArray(Charsets.ISO_8859_1)
        val answer = runCatching { first.client.run(installCommand(dropbear, content.size), content) }.getOrElse { "" }
        val said = answer.lines().map { it.trim() }
        val hadFile = said.any { it.startsWith(INSTALLED) }
        val path = said.firstNotNullOfOrNull { line ->
            listOf(INSTALLED, INSTALLED_FIRST).firstOrNull(line::startsWith)?.let { shownText(line.removePrefix(it)) }
        }
        if (path == null) {
            if (UNCHANGED !in said) {
                return KeyInstallResult.Failed("The server didn't confirm the change. Its old Keys are probably still in place: check before you close other Sessions.")
            }
            val reason = shownText(said.filter { it != UNCHANGED }.joinToString(" "))
            return KeyInstallResult.Failed("Not changed. " + if (reason.isEmpty()) "The server couldn't write the File." else "The server said: $reason")
        }
        val failure = runCatching {
            Login(spec, login).use {
                val works = runCatching { WORKS in it.client.run("echo; echo $WORKS").lines().map(String::trim) }.getOrDefault(false)
                if (!works) throw IOException("The login worked, but got no Shell: options of the Key may forbid it.")
            }
        }.exceptionOrNull()
        if (failure == null) {
            runCatching { first.client.run(forgetCommand(dropbear)) }
            return KeyInstallResult.Installed(path, withKey = login is AuthMethod.PrivateKey || login is AuthMethod.HardwareKey)
        }
        val restored = runCatching { RESTORED in first.client.run(restoreCommand(dropbear, hadFile)).lines().map { it.trim() } }.getOrDefault(false)
        val why = "Caret couldn't use the new login. ${failure.message}"
        return KeyInstallResult.Failed(
            when {
                restored -> "The old Keys are back. $why"
                hadFile -> "$why The old Keys couldn't be put back either: they are in $path.caret-old on the server."
                else -> "$why The new Keys are still in $path."
            },
        )
    }

    /** A connected, signed-in client and its Jump Hosts. Failing, it throws with a message for the user. */
    private inner class Login(spec: ConnectionSpec, auth: AuthMethod) : Closeable {
        val client: SshClient = backend.newClient(policy = spec.policy)
        val dropbear: Boolean get() = client.serverVersion.startsWith("dropbear", ignoreCase = true)
        private val hops: ProxyChainResources

        init {
            val label = "${spec.username}@${spec.hostname}:${spec.port}"
            val verifier = verifierFor(label)
            val prompters = spec.copy(authMethod = auth).prompters(label)
            prompters.forEach { (prompter, asking) -> keyboardInteractiveGate.label(prompter, asking) }
            val tracer = ConnectTracer()
            try {
                hops = connectChainAndAuthenticate(
                    backend, client, spec.proxyHops, spec.hostname, spec.port, spec.username, auth, verifier,
                    signOwner = this, signatureLog = signatureLog, tracer = tracer,
                )
            } catch (e: Exception) {
                runCatching { client.close() }
                tracer.fail(e)
                // A Jump Host's own login may be what was refused.
                val failedAt = tracer.snapshot().hops.indexOfFirst { it.failed }
                throw IOException(describeConnectFailure(e, spec.proxyHops.getOrNull(failedAt)?.authMethod ?: auth), e)
            } finally {
                hostVerificationGate.cancel(verifier)
                prompters.forEach { (prompter, _) -> keyboardInteractiveGate.cancel(prompter) }
            }
        }

        override fun close() {
            runCatching { client.close() }
            hops.disconnect()
        }
    }
}

/** What [command] prints once given [input]. A server that keeps it waiting loses the connection. */
private fun SshClient.run(command: String, input: ByteArray = ByteArray(0)): String = runRaw(command, input).fromRaw()

private fun SshClient.runRaw(command: String, input: ByteArray = ByteArray(0)): String {
    val timer = Timer("key-install", true)
    timer.schedule(COMMAND_TIMEOUT_MS) { runCatching { close() } }
    try {
        return exec(command).use { channel ->
            // It may have given up before reading; what it printed says why.
            runCatching {
                channel.output.write(input)
                channel.output.flush()
                channel.output.close()
            }
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4 * 1024)
            var read = channel.input.read(buffer)
            while (read >= 0) {
                out.write(buffer, 0, read)
                if (out.size() > MAX_ANSWER_BYTES) throw IOException("answer too long")
                read = channel.input.read(buffer)
            }
            out.toString("ISO-8859-1")
        }
    } finally {
        timer.cancel()
    }
}

/**
 * Sets `f`, the file the server reads. OpenWrt's Dropbear reads root's Keys from /etc/dropbear, every
 * other Dropbear (Debian's too, which has that folder as well) from the home folder like OpenSSH. A
 * link is followed, so it stays one.
 *
 * What they answer starts on a line of its own: a startup file may have printed something before it.
 *
 * The commands run under `sh` whatever the login shell is, so they hold no single quote, backslash or
 * exclamation mark, which fish and csh would read in their own way.
 */
private fun findFile(dropbear: Boolean): String =
    "exec 2>&1; umask 077; f=\$HOME/.ssh/authorized_keys; " +
        (
            if (dropbear) {
                "if [ \"\$(id -u)\" = 0 ] && { [ -e /etc/openwrt_release ] || [ -e /etc/dropbear/authorized_keys ]; }; " +
                    "then f=/etc/dropbear/authorized_keys; fi; "
            } else {
                ""
            }
            ) +
        "if [ -L \"\$f\" ]; then f=\$(readlink -f \"\$f\"); fi; "

/** Prints where the file is and all of it. An end that is missing means it couldn't be read. */
internal fun readCommand(dropbear: Boolean): String = "sh -c '" + findFile(dropbear) +
    "if [ -e \"\$f\" ]; then echo; echo \"$KEYS_IN\$f\"; cat \"\$f\" && echo && echo $END; " +
    "else echo; echo \"$NO_KEYS_IN\$f\"; echo; echo $END; fi'"

/** Reads the new file from its input, all [size] bytes or nothing, and swaps it in with one rename. */
internal fun installCommand(dropbear: Boolean, size: Int): String = "sh -c '" + findFile(dropbear) +
    "n=\$f.caret-new; o=\$f.caret-old; said=\"$INSTALLED\"; " +
    "[ -n \"\$f\" ] && mkdir -p \"\${f%/*}\" && cat > \"\$n\" && [ \$(wc -c < \"\$n\") -eq $size ] && " +
    "if [ -e \"\$f\" ]; then cp -p \"\$f\" \"\$o\"; else said=\"$INSTALLED_FIRST\"; rm -f \"\$o\"; fi && " +
    "mv -f \"\$n\" \"\$f\" && echo && echo \"\$said\$f\" || { rm -f \"\$n\"; echo; echo $UNCHANGED; }'"

/** Only after [installCommand] said whether there was a file before: without one, none is what to go back to. */
internal fun restoreCommand(dropbear: Boolean, hadFile: Boolean): String = "sh -c '" + findFile(dropbear) +
    (if (hadFile) "mv -f \"\$f.caret-old\" \"\$f\"" else "rm -f \"\$f\"") + " && echo && echo $RESTORED'"

internal fun forgetCommand(dropbear: Boolean): String = "sh -c '" + findFile(dropbear) + "rm -f \"\$f.caret-old\"'"
