package xyz.frentzel.caret.feature.session

import xyz.frentzel.caret.core.db.entities.HostEntity

/**
 * A session can outlive its server's row, and its id then no longer resolves. It falls back to the host portion of [identity], not the whole string,
 * since the identity is shown in full next to it.
 *
 * Takes [hostId]/[identity] and not a `SessionSummary`, which owns a live connection, so this stays
 * JVM-testable.
 */
fun sessionDisplayName(hostId: Long?, identity: String, hosts: List<HostEntity>): String {
    val host = hostId?.let { id -> hosts.firstOrNull { it.id == id } }
    if (host != null) return host.label ?: host.hostname
    return identity.substringAfter('@').substringBeforeLast(':').ifEmpty { identity }
}
