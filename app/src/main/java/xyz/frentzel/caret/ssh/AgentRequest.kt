package xyz.frentzel.caret.ssh

import java.io.File
import xyz.frentzel.caret.ssh.sign.verifySshSignature
import xyz.frentzel.caret.ssh.wire.SSH_RSA
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader

private const val USERAUTH_REQUEST = 50
private const val HOSTBOUND = "publickey-hostbound-v00@openssh.com"
private const val SSHSIG_MAGIC = "SSHSIG"
private const val MAX_BINDINGS = 16

/**
 * What a Host asks a forwarded Key to sign, read from the data itself. Everything in it comes from
 * that Host, so text is only accepted in a shape that can't imitate the rest of a prompt, and a
 * [Login]'s destination only with that destination's own proof ([AgentBindings]).
 */
internal sealed interface AgentRequest {
    /** A login as [user]; [destination] is the Host Key it goes to, or null if nothing proves it. */
    data class Login(val user: String, val destination: SshPublicKey?) : AgentRequest

    /** Data signed for one purpose (`ssh-keygen -Y sign`): "git" for commits and tags. No server takes it as a login. [digest] is of the data itself. */
    data class Signed(val purpose: String, val digest: SignedDigest? = null) : AgentRequest

    /** Neither: it could be anything. */
    data object Unidentified : AgentRequest
}

/**
 * The SSH connections one agent client is making (`session-bind@openssh.com`, OpenSSH 8.9 and later).
 * The client sends the destination's Host Key with that Host's signature of the session's id, and a
 * login is signed over the same id: so a login matching a binding can only be used at that Host.
 *
 * One per agent channel, used by its serve loop alone.
 */
internal class AgentBindings {
    private class Binding(val hostKey: SshPublicKey, val sessionId: ByteArray, val forwarding: Boolean)

    private val bindings = mutableListOf<Binding>()

    /** The extension's contents, after its name. False if refused, by the rules OpenSSH's agent has. */
    fun bind(contents: SshWireReader): Boolean {
        val hostKey = SshPublicKey.fromBlob(contents.string())
        val sessionId = contents.string()
        val signature = contents.string()
        val forwarding = contents.bool()
        contents.requireEnd()
        // SHA-1 proves nothing worth showing.
        if (SshWireReader(signature).utf8() == SSH_RSA) return false
        if (!verifySshSignature(hostKey, sessionId, signature)) return false
        // Bound to a login already: a later binding could only be there to change what it's called.
        if (bindings.any { !it.forwarding }) return false
        bindings.firstOrNull { it.sessionId.contentEquals(sessionId) }?.let { return it.hostKey == hostKey }
        if (bindings.size >= MAX_BINDINGS) return false
        bindings += Binding(hostKey, sessionId, forwarding)
        return true
    }

    fun destinationOf(sessionId: ByteArray): SshPublicKey? =
        bindings.lastOrNull()?.takeIf { !it.forwarding && it.sessionId.contentEquals(sessionId) }?.hostKey
}

internal fun readAgentRequest(data: ByteArray, key: SshPublicKey, bindings: AgentBindings): AgentRequest =
    readLogin(data, key, bindings) ?: readSigned(data) ?: AgentRequest.Unidentified

/** RFC 4252 section 7: the session id, then the login request as sent, the Key in it. */
private fun readLogin(data: ByteArray, key: SshPublicKey, bindings: AgentBindings): AgentRequest.Login? = runCatching {
    val reader = SshWireReader(data)
    val sessionId = reader.string()
    if (reader.byte() != USERAUTH_REQUEST) return null
    val user = reader.utf8()
    if (reader.utf8() != "ssh-connection") return null
    val method = reader.utf8()
    if (method != "publickey" && method != HOSTBOUND) return null
    if (!reader.bool()) return null
    reader.string() // the algorithm
    val offered = SshPublicKey.fromBlob(reader.string())
    if ((offered.certificate?.key ?: offered) != key) return null
    val hostKey = if (method == HOSTBOUND) SshPublicKey.fromBlob(reader.string()) else null
    reader.requireEnd()
    if (!isPlainText(user) || ' ' in user) return null
    val proven = bindings.destinationOf(sessionId)
    AgentRequest.Login(user, proven?.takeIf { hostKey == null || hostKey == it })
}.getOrNull()

/** OpenSSH's PROTOCOL.sshsig: the magic, a purpose, a reserved field, the hash's name and the hash. */
private fun readSigned(data: ByteArray): AgentRequest.Signed? = runCatching {
    val reader = SshWireReader(data)
    if (reader.raw(SSHSIG_MAGIC.length).toString(Charsets.US_ASCII) != SSHSIG_MAGIC) return null
    val purpose = reader.utf8()
    reader.string()
    val (algorithm, hashLength) = when (reader.utf8()) {
        "sha256" -> "SHA-256" to 32
        "sha512" -> "SHA-512" to 64
        else -> return null
    }
    val hash = reader.string()
    if (hash.size != hashLength) return null
    reader.requireEnd()
    AgentRequest.Signed(purpose, SignedDigest(algorithm, hash.toHex())).takeIf { isPlainText(purpose) && '"' !in purpose }
}.getOrNull()

/** Short printable ASCII: no line breaks, look-alikes or text that runs the other way. */
private fun isPlainText(text: String) = text.length in 1..64 && text.all { it in ' '..'~' }

/** How a request reads to the user, and its [purpose] in short, for the history. */
internal class AgentPrompt(val prompt: SignPrompt, val purpose: String)

/**
 * [request] as a question, who asks, then the facts: any warning, what Caret has checked, and last,
 * in a paragraph of its own, what the Host only says, so its text can't pass for the rest.
 * [host] is asking, [found] is what it runs meanwhile ([RemoteCommands]), and [nameOf] names the Host
 * behind a Host Key, if Caret knows it. [git] is the commit or tag itself, proven to be what is signed.
 */
internal fun describe(
    request: AgentRequest,
    host: String,
    keyLabel: String,
    found: List<RemoteCommand>,
    git: GitContent? = null,
    nameOf: (SshPublicKey) -> String?,
): AgentPrompt {
    fun prompt(title: String, facts: List<String> = emptyList(), warning: String? = null) = SignPrompt(
        title,
        "Requested by $host",
        listOfNotNull(
            warning,
            (facts + "Key: $keyLabel").joinToString("\n"),
            // Without a proven purpose, the process that asked is one more clue.
            commandLines(found, host, withProcess = warning != null).joinToString("\n"),
        ).joinToString("\n\n"),
    )
    return when (request) {
        is AgentRequest.Login -> {
            val username = "Username: ${request.user}"
            val destination = request.destination?.let { it.certificate?.key ?: it }
            val name = destination?.let(nameOf)
            when {
                destination == null -> AgentPrompt(
                    prompt("Sign In to an unproven Host?", listOf(username), "$host did not prove where this login goes."),
                    "Authentication as ${request.user}",
                )
                name == null -> AgentPrompt(
                    prompt("Sign In to an unknown Host?", listOf(username, "Host Key: ${destination.sha256Fingerprint}")),
                    "Authentication to an unknown Host as ${request.user}",
                )
                else -> AgentPrompt(prompt("Sign In to $name?", listOf(username)), "Authentication to $name as ${request.user}")
            }
        }
        is AgentRequest.Signed -> when {
            request.purpose != "git" -> AgentPrompt(prompt("Sign data for \"${request.purpose}\"?"), "\"${request.purpose}\"")
            git == null -> AgentPrompt(prompt("Sign Git data?"), "Git data")
            else -> AgentPrompt(prompt("Sign a ${git.kind}?", git.facts), git.kind)
        }
        AgentRequest.Unidentified -> AgentPrompt(
            prompt("Sign unidentified data?", warning = "Caret cannot identify the data. Approve only if you expect this request."),
            "Unidentified data",
        )
    }
}

/**
 * Host Keys these services publish, so that a login to one has a name on a phone that never connected
 * to it. Only for that: nothing here makes a connection trusted.
 * https://api.github.com/meta, https://docs.gitlab.com/user/gitlab_com/,
 * https://docs.codeberg.org/security/ssh-fingerprint/ (read 2026-12-25)
 */
private val PUBLISHED_HOST_KEYS = mapOf(
    "SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU" to "github.com",
    "SHA256:p2QAMXNIC1TJYWeIOttrVc98/R1BUFWu3/LiyKgUfQM" to "github.com",
    "SHA256:uNiVztksCsDhcc0u9e8BujQXVUpKZIDTMczCvj3tD2s" to "github.com",
    "SHA256:eUXGGm1YGsMAS7vkcx6JOJdOGHPem5gQp4taiCfCLB8" to "gitlab.com",
    "SHA256:HbW3g8zUjNSksFbqTiUWPWg2Bq1x8xdGUrliXFzSnUw" to "gitlab.com",
    "SHA256:ROQFvPThGrW4RuWLoL9tq9I9zJ42fK4XywyRtbOz/EQ" to "gitlab.com",
    "SHA256:mIlxA9k46MmM6qdJOdMnAQpzGxF4WIVVL+fj+wZbw0g" to "codeberg.org",
    "SHA256:T9FYDEHELhVkulEKKwge5aVhVTbqCW0MIRwAfpARs/E" to "codeberg.org",
    "SHA256:6QQmYi4ppFS4/+zSZ5S4IU+4sa6rwvQ4PbhCtPEBekQ" to "codeberg.org",
)

/** The Host [key] belongs to: a published one, or one the user trusted. A key marked `@revoked` has no name. */
internal fun hostNameOf(knownHosts: File, key: SshPublicKey): String? {
    val entries = trustedHostLines(knownHosts).filter { it.key?.bareKey == key.bareKey }
    if (entries.any { it.isRevoked }) return null
    return PUBLISHED_HOST_KEYS[key.sha256Fingerprint]
        ?: entries.lastOrNull { it.isPlain && !it.isHashed }?.hostPatterns?.substringBefore(',')
}
