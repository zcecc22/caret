package xyz.frentzel.caret.ssh.sshj

import java.security.PublicKey
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import xyz.frentzel.caret.ssh.port.HostKeyCheck

/** sshj's verifier interface over Caret's [HostKeyCheck]. A key that can't be encoded is refused. */
internal class SshjHostKeyVerifier(private val check: HostKeyCheck) : HostKeyVerifier {
    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
        val sshKey = runCatching { sshjPublicKey(key) }.getOrNull() ?: return false
        return check.verify(hostname, port, sshKey)
    }

    override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = check.knownKeyTypes(hostname, port)
}
