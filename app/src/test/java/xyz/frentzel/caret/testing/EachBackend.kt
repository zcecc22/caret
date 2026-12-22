package xyz.frentzel.caret.testing

import org.junit.Assume.assumeFalse
import org.junit.runners.Parameterized
import xyz.frentzel.caret.ssh.mina.MinaBackend
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.sshj.SshjBackend

/**
 * A test class that runs once per backend: sshj, which the app ships, and MINA (test sources only),
 * which proves the port fits a second library. Subclasses carry `@RunWith(Parameterized::class)`.
 */
abstract class EachBackend(val backendName: String) {
    val backend: SshBackend = BACKENDS.getValue(backendName)

    /** A case [name] can't run: skipped with [reason], so it shows up, never as a silent pass. */
    fun skipOn(name: String, reason: String) = assumeFalse("$name: $reason", backendName == name)

    companion object {
        private val BACKENDS = mapOf("sshj" to SshjBackend, "mina" to MinaBackend)

        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun backends(): List<String> = BACKENDS.keys.toList()
    }
}
