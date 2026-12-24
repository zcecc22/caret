package xyz.frentzel.caret.testing

import java.io.File
import java.security.Provider
import java.security.Security
import xyz.frentzel.caret.ssh.AuthMethod
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.SignTarget
import xyz.frentzel.caret.ssh.connectAndAuthenticate
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.port.Negotiated
import xyz.frentzel.caret.ssh.port.PtySpec
import xyz.frentzel.caret.ssh.port.SshBackend

/**
 * Connects with [policy], logs in, has a shell echo a line, and returns what was negotiated. Proves the
 * whole transport works under that key exchange, not just that KEXINIT agreed on a name.
 */
fun negotiateAndRun(
    backend: SshBackend,
    dir: File,
    port: Int,
    user: String,
    auth: AuthMethod,
    policy: CryptoPolicy = CryptoPolicy.MODERN,
): Negotiated {
    val gate = HostVerificationGate()
    val verifier = verifierIn(dir, gate)
    return HostKeyAnswerer(gate).use {
        backend.newClient(policy = policy).use { ssh ->
            try {
                connectAndAuthenticate(ssh, "127.0.0.1", port, user, auth, verifier, SignTarget(Any(), "test"), backend.keyFormats)
                // The PTY or the server's shell sends back what it is given.
                ssh.openShell(PtySpec("xterm-256color", 80, 24), agent = null).use { shell ->
                    shell.output.write("hi\n".toByteArray())
                    shell.output.flush()
                    val seen = StringBuilder()
                    while (!seen.contains("hi")) {
                        val byte = shell.input.read()
                        check(byte >= 0) { "the shell ended after: $seen" }
                        seen.append(byte.toChar())
                    }
                }
                checkNotNull(ssh.negotiated) { "nothing recorded as negotiated" }
            } finally {
                verifier.cancel()
            }
        }
    }
}

/**
 * Runs [block] with the JVM's own SunJCE provider removed, so ML-KEM comes from Bouncy Castle, the
 * implementation a phone uses (Android has no ML-KEM of its own). On a phone sshj reaches it through
 * its no-`javax.crypto.KEM` fallback; this JVM always has that API, so here it goes through BC's
 * JCA KEM, the same engine. Put back where it was after.
 */
fun <T> withoutSunJce(block: () -> T): T {
    val providers = Security.getProviders()
    val index = providers.indexOfFirst { it.name == "SunJCE" }
    check(index >= 0) { "no SunJCE provider" }
    val sunJce: Provider = providers[index]
    Security.removeProvider(sunJce.name)
    try {
        val kemProviders = Security.getProviders().filter { p -> p.getService("KEM", "ML-KEM") != null }.map { it.name }
        check(kemProviders == listOf("BC")) { "ML-KEM is served by $kemProviders, not Bouncy Castle alone" }
        return block()
    } finally {
        Security.insertProviderAt(sunJce, index + 1)
    }
}
