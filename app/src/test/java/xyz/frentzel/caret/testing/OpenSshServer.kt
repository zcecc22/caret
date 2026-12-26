package xyz.frentzel.caret.testing

import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.rules.ExternalResource

/**
 * The machine's own OpenSSH server, started as the current user on a random port: a cross-check
 * that the client works against the server most hosts run, not only against [TestSshServer].
 *
 * Without root it can only accept key logins (password and keyboard-interactive need PAM), and
 * every session runs a fixed script through `ForceCommand`, never the user's shell, so the test
 * cannot touch anything of theirs. Skips when `sshd` or `ssh-keygen` is missing; CI installs them.
 *
 * With [runCommands] a command does run, but with [home] as its home folder, whose
 * `.ssh/authorized_keys` signs in as well.
 *
 * `ForceCommand` wins over a Key's own `command=`. To test that option, turn [forceCommand] off, and
 * then give every Key a `command=` ([sessionCommand], or a harmless one): one without gets the user's
 * real shell and home folder.
 *
 * [extraConfig] goes at the end of `sshd_config`, for example a `KexAlgorithms` line.
 */
class OpenSshServer(
    private val extraConfig: String = "",
    private val runCommands: Boolean = false,
    private val forceCommand: Boolean = true,
    private val allowAgent: Boolean = false,
) : ExternalResource() {
    lateinit var dir: File
        private set

    var port = 0
        private set

    val home: File get() = File(dir, "home")

    /** The script every session runs. */
    val sessionCommand: String get() = File(dir, "session.sh").path

    val user: String = checkNotNull(System.getProperty("user.name"))

    val hostPublicKeyLine: String get() = File(dir, "host_key.pub").readText().trim()

    private var process: Process? = null

    override fun before() {
        assumeTrue("no OpenSSH server installed", File(SSHD).canExecute() && File(SSH_KEYGEN).canExecute())
        assumeTrue("sshd needs $PRIVSEP_DIR", File(PRIVSEP_DIR).isDirectory)
        dir = Files.createTempDirectory("caret-openssh").toFile()
        run(SSH_KEYGEN, "-q", "-t", "ed25519", "-N", "", "-C", "caret-test-host", "-f", File(dir, "host_key").path)
        File(dir, "authorized_keys").writeText("")
        home.mkdir()
        val script = File(sessionCommand)
        script.writeText(
            """
            |#!/bin/sh
            |[ -z "${'$'}SSH_ORIGINAL_COMMAND" ] || ${if (runCommands) "{ export HOME=${home.path}; cd \"\$HOME\" && exec sh -c \"\$SSH_ORIGINAL_COMMAND\"; }" else "exit 1"}
            |echo "$READY"
            |exec cat
            |""".trimMargin(),
        )
        script.setExecutable(true)
        port = ServerSocket(0).use { it.localPort }
        File(dir, "sshd_config").writeText(
            """
            |ListenAddress 127.0.0.1
            |Port $port
            |HostKey ${dir.path}/host_key
            |AuthorizedKeysFile ${dir.path}/authorized_keys ${home.path}/.ssh/authorized_keys
            |PidFile none
            |UsePAM no
            |StrictModes no
            |PasswordAuthentication no
            |KbdInteractiveAuthentication no
            |PubkeyAuthentication yes
            |${if (forceCommand) "ForceCommand ${script.path}" else ""}
            |AllowTcpForwarding yes
            |AllowAgentForwarding ${if (allowAgent) "yes" else "no"}
            |X11Forwarding no
            |PrintMotd no
            |LogLevel ERROR
            |""".trimMargin() + extraConfig.trim().let { if (it.isEmpty()) "" else "$it\n" },
        )
        start()
    }

    private fun start() {
        process = ProcessBuilder(SSHD, "-D", "-e", "-f", File(dir, "sshd_config").path)
            .redirectErrorStream(true)
            .redirectOutput(File(dir, "sshd.log"))
            .start()
        waitFor(message = "sshd did not start: ${File(dir, "sshd.log").takeIf { it.exists() }?.readText()}") {
            runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess
        }
    }

    private fun stop() {
        process?.let {
            it.destroy()
            if (!it.waitFor(5, TimeUnit.SECONDS)) it.destroyForcibly().waitFor()
        }
    }

    /** Restarts with a Certificate for the same Host Key, from a CA of its own; [options] go to `ssh-keygen -s`. */
    fun certifyHost(vararg options: String) {
        val ca = File(dir, "host_ca")
        if (!ca.exists()) run(SSH_KEYGEN, "-q", "-t", "ed25519", "-N", "", "-C", "caret-test-ca", "-f", ca.path)
        run(SSH_KEYGEN, "-q", "-s", ca.path, "-h", "-I", "caret-test-host", *options, File(dir, "host_key.pub").path)
        val config = File(dir, "sshd_config")
        val line = "HostCertificate ${dir.path}/host_key-cert.pub\n"
        if (line !in config.readText()) config.appendText(line)
        stop()
        start()
    }

    override fun after() {
        stop()
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    fun authorize(publicKeyLine: String) {
        File(dir, "authorized_keys").appendText(publicKeyLine.trim() + "\n")
    }

    /**
     * A user certificate for [publicKeyLine], made by `ssh-keygen -s` with a fresh CA that
     * `authorized_keys` trusts (`cert-authority`), valid for [user] forever.
     */
    fun signUserCertificate(publicKeyLine: String, name: String): String {
        val ca = File(dir, "ca_$name")
        if (!ca.exists()) {
            run(SSH_KEYGEN, "-q", "-t", "ed25519", "-N", "", "-C", "caret-test-ca", "-f", ca.path)
            authorize("cert-authority " + File("${ca.path}.pub").readText().trim())
        }
        val key = File(dir, "user_$name.pub")
        key.writeText(publicKeyLine.trim() + "\n")
        run(SSH_KEYGEN, "-q", "-s", ca.path, "-I", "caret-test-$name", "-n", user, key.path)
        return File(dir, "user_$name-cert.pub").readText().trim()
    }

    /** `ssh-keygen -l`: OpenSSH's own fingerprint of its host key. */
    fun hostKeyFingerprint(): String =
        run(SSH_KEYGEN, "-l", "-E", "sha256", "-f", File(dir, "host_key.pub").path).split(" ")[1]

    private fun run(vararg command: String): String {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "${command.first()} failed: $out" }
        return out
    }

    companion object {
        const val READY = "caret-sshd-ready"
        private const val SSHD = "/usr/sbin/sshd"
        private const val SSH_KEYGEN = "/usr/bin/ssh-keygen"
        private const val PRIVSEP_DIR = "/run/sshd"
    }
}
