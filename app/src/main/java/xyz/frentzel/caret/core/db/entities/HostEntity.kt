package xyz.frentzel.caret.core.db.entities


/**
 * A saved SSH destination. The secret side of auth lives in CredentialEntity, referenced by id.
 *
 * [credentialId] and [proxyJumpHostId] are foreign keys with `ON DELETE RESTRICT` (see
 * [xyz.frentzel.caret.core.db.CaretDatabase.SCHEMA]).
 */
data class HostEntity(
    val id: Long = 0,
    val label: String?,
    val hostname: String,
    val port: Int,
    val username: String,
    val credentialId: Long,
    val lastConnectedAt: Long?,
    val createdAt: Long,
    /**
     * N hops fall out of chaining, so there is no list or join table: if the host this points at has
     * its own [proxyJumpHostId], resolveProxyChain walks the whole pointer chain.
     *
     * This one is a foreign key with `ON DELETE RESTRICT`, because there is no default jump host to
     * fall back on: lose the row and the host is unreachable. A dangling id can still arrive from
     * outside the database, and `resolveProxyChain` reports that as a connect-time error.
     */
    val proxyJumpHostId: Long? = null,
    /** Null = ungrouped. A foreign key with `ON DELETE SET NULL`: deleting a group ungroups its hosts. */
    val groupId: Long? = null,
    /** Row accent override. Null falls through to the group's colour. */
    val color: Int? = null,
    /** Manual-order slot within this host's section. Null until manual order is seeded. */
    val agentForwarding: Boolean = false,
    /**
     * Offer the older key exchanges, ciphers and MACs too ([xyz.frentzel.caret.ssh.port.CryptoPolicy.LEGACY]),
     * for servers and network gear that know nothing newer. Off: the modern set only.
     */
    val allowLegacyAlgorithms: Boolean = false,
    /**
     * The keys this host may be offered through agent forwarding, in the order picked. Stored in
     * `host_agent_keys`: deleting a key removes it here too, and an id that no longer exists when the
     * host is saved is dropped, which fails closed.
     */
    val agentKeyIds: List<Long> = emptyList(),
)
