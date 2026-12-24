package xyz.frentzel.caret.core.ui

import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.isSshKey

/**
 * The keys that may be offered for [host] right now, out of [requestedIds]. Empty means nothing is forwarded:
 * a deleted host, forwarding switched off, a key since deleted or de-selected all fail closed rather
 * than forward something nobody agreed to.
 */
internal suspend fun offeredAgentKeys(
    host: HostEntity?,
    requestedIds: List<Long>,
    lookup: suspend (Long) -> CredentialEntity?,
): List<CredentialEntity> {
    if (host == null || !host.agentForwarding) return emptyList()
    val selected = host.agentKeyIds
    return requestedIds
        .filter { it in selected }
        .mapNotNull { lookup(it) }
        .filter { it.isSshKey() }
}
