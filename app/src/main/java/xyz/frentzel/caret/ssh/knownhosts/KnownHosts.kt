package xyz.frentzel.caret.ssh.knownhosts

import java.io.File
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import xyz.frentzel.caret.ssh.sign.verifySshSignature
import xyz.frentzel.caret.ssh.wire.ECDSA_NISTP256
import xyz.frentzel.caret.ssh.wire.ECDSA_NISTP384
import xyz.frentzel.caret.ssh.wire.ECDSA_NISTP521
import xyz.frentzel.caret.ssh.wire.SSH_ED25519
import xyz.frentzel.caret.ssh.wire.SSH_RSA
import xyz.frentzel.caret.ssh.wire.SshCertificate
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import xyz.frentzel.caret.ssh.wire.SshWireReader

const val MARKER_REVOKED = "@revoked"
const val MARKER_CERT_AUTHORITY = "@cert-authority"

/** The host key types a `@cert-authority` line can vouch for: every plain type, as a certificate. */
private val CERTIFIED_HOST_KEY_TYPES =
    listOf(SSH_ED25519, ECDSA_NISTP256, ECDSA_NISTP384, ECDSA_NISTP521, SSH_RSA).map { "$it-cert-v01@openssh.com" }

/**
 * One line of an OpenSSH `known_hosts` file. [line] is kept verbatim, so a rewrite never changes a
 * line it didn't mean to. Comments, blank lines and lines that don't parse have no [key] and match
 * nothing; they are kept on rewrite like any other line.
 */
class KnownHostsEntry private constructor(
    val line: String,
    val marker: String?,
    val hostPatterns: String?,
    val key: SshPublicKey?,
) {
    private val matcher: HostMatcher? = hostPatterns?.let { runCatching { HostMatcher.of(it) }.getOrNull() }

    val isRevoked: Boolean get() = marker == MARKER_REVOKED

    val isCertAuthority: Boolean get() = marker == MARKER_CERT_AUTHORITY

    val isPlain: Boolean get() = key != null && marker == null

    val isHashed: Boolean get() = hostPatterns?.startsWith("|1|") == true

    /** [host] as [hostString] writes it: lowercased, `[host]:port` unless the port is 22. */
    fun matchesHost(host: String): Boolean = key != null && matcher?.matches(host) == true

    /** Whether this line speaks for [type] at [host]. A CA line covers every certificate type. */
    fun appliesTo(type: String, host: String): Boolean =
        matchesHost(host) && (key?.type == type || (isCertAuthority && type.endsWith("-cert-v01@openssh.com")))

    /**
     * True if this line trusts [presented]: the same key, or, for a CA line, a host certificate it
     * signed for [hostname] that is valid at [nowEpochSeconds].
     *
     * The CA check is complete here, as OpenSSH makes it: a host certificate, not a user one; the
     * CA's signature verifies and isn't SHA-1; [hostname] is one of its principals, or it names none;
     * the time is inside its window; it has no critical options. The SSH library checks none of it.
     *
     * A certificate for a key a plain line already names is that same key, so it is trusted too. So is
     * the key in a certificate a plain line names: Caret saved those itself until 0.19.1.
     */
    fun trusts(
        presented: SshPublicKey,
        hostname: String,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000,
    ): Boolean = when {
        key == null || isRevoked -> false
        isCertAuthority -> presented.certificate?.let { certifiedBy(it, hostname, nowEpochSeconds) } == true
        else -> presented.bareKey == key.bareKey
    }

    private fun certifiedBy(certificate: SshCertificate, hostname: String, now: Long): Boolean =
        certificate.signatureKey == key &&
            certificate.isHostCertificate &&
            (certificate.principals.isEmpty() || hostname.lowercase() in certificate.principals.map { it.lowercase() }) &&
            certificate.isValidAt(now) &&
            !certificate.hasCriticalOptions &&
            SshWireReader(certificate.signature).utf8() != SSH_RSA &&
            verifySshSignature(key, certificate.signedData, certificate.signature)

    /** True if this `@revoked` line revokes [presented], its certified key, or the CA that signed it. */
    fun revokes(host: String, presented: SshPublicKey): Boolean {
        if (!isRevoked || !matchesHost(host)) return false
        return presented.bareKey == key?.bareKey || presented.certificate?.signatureKey == key
    }

    /** The key types this line makes known for its host, for key exchange to prefer. */
    fun knownTypes(): List<String> = when {
        key == null || isRevoked -> emptyList()
        isCertAuthority -> CERTIFIED_HOST_KEY_TYPES
        else -> listOf(key.keyType)
    }

    companion object {
        fun parse(line: String): KnownHostsEntry {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return KnownHostsEntry(line, null, null, null)
            val tokens = trimmed.split(Regex("\\s+"))
            var i = 0
            val marker = tokens[0].takeIf { it == MARKER_REVOKED || it == MARKER_CERT_AUTHORITY }?.also { i++ }
            val hosts = tokens.getOrNull(i++)
            val type = tokens.getOrNull(i++)
            val blob = tokens.getOrNull(i)
            val key = if (hosts == null || type == null || blob == null) {
                null
            } else {
                runCatching { SshPublicKey.fromBlob(Base64.getDecoder().decode(blob)) }.getOrNull()?.takeIf { it.type == type }
            }
            return KnownHostsEntry(line, marker, hosts.takeIf { key != null }, key)
        }

        /** A new line in the shape OpenSSH writes. */
        fun of(marker: String?, hostPatterns: String, key: SshPublicKey): KnownHostsEntry =
            parse(listOfNotNull(marker, hostPatterns, key.line()).joinToString(" "))
    }
}

/** How `known_hosts` names a host: lowercased, and `[host]:port` unless the port is 22. */
fun hostString(hostname: String, port: Int): String {
    val lower = hostname.lowercase()
    return if (port != 22) "[$lower]:$port" else lower
}

/** Every line of [file], in order; an absent file has none. */
fun readKnownHosts(file: File): List<KnownHostsEntry> =
    if (file.exists()) file.readLines().map(KnownHostsEntry::parse) else emptyList()

/**
 * OpenSSH host patterns: a comma list where `!` negates, `*` and `?` are wildcards, and `|1|salt|hash`
 * is a hashed name (HMAC-SHA1 of the host string keyed with the salt). A list matches if some plain
 * pattern does and no negated one does.
 */
internal sealed interface HostMatcher {
    fun matches(host: String): Boolean

    class Exact(private val pattern: String) : HostMatcher {
        override fun matches(host: String) = pattern == host
    }

    class Wildcard(pattern: String) : HostMatcher {
        private val regex = Regex(
            "^" + pattern.map { c ->
                when (c) {
                    '*' -> ".*"
                    '?' -> "."
                    else -> Regex.escape(c.toString())
                }
            }.joinToString("") + "$",
        )

        override fun matches(host: String) = regex.matches(host)
    }

    class Hashed(private val pattern: String) : HostMatcher {
        private val saltText: String
        private val salt: ByteArray

        init {
            val parts = pattern.split('|')
            require(parts.size == 4) { "unrecognised hashed host" }
            saltText = parts[2]
            salt = Base64.getDecoder().decode(saltText)
        }

        override fun matches(host: String): Boolean {
            val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(salt, "HmacSHA1")) }
            val hash = Base64.getEncoder().encodeToString(mac.doFinal(host.toByteArray(Charsets.UTF_8)))
            return pattern == "|1|$saltText|$hash"
        }
    }

    class Negated(val inner: HostMatcher) : HostMatcher {
        /** A line that is only a negation never matches positively. */
        override fun matches(host: String) = false
    }

    class AnyOf(private val matchers: List<HostMatcher>) : HostMatcher {
        override fun matches(host: String): Boolean {
            var positive = false
            for (matcher in matchers) {
                if (matcher is Negated) {
                    if (matcher.inner.matches(host)) return false
                } else if (matcher.matches(host)) {
                    positive = true
                }
            }
            return positive
        }
    }

    companion object {
        fun of(pattern: String): HostMatcher = when {
            ',' in pattern -> AnyOf(pattern.split(',').map(::of))
            pattern.startsWith("!") -> Negated(of(pattern.substring(1)))
            pattern.startsWith("|1|") -> Hashed(pattern)
            '*' in pattern || '?' in pattern -> Wildcard(pattern)
            else -> Exact(pattern)
        }
    }
}
