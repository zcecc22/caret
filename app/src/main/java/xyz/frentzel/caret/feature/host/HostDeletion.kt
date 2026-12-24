package xyz.frentzel.caret.feature.host

import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.db.entities.isSshKey

/**
 * `null` when the delete may proceed, else a message naming the dependents.
 *
 * `proxyJumpHostId` is a `RESTRICT` foreign key, so the database would refuse with a raw
 * `SQLiteConstraintException`. Checking first turns that into something a user can read.
 *
 * A block, never a repair: detaching the dependents or cascading would silently turn a bastioned
 * host into a direct connection, which either fails outright or quietly connects somewhere the user
 * never intended.
 */
fun hostDeleteBlockReason(host: HostEntity, dependents: List<HostEntity>): String? {
    if (dependents.isEmpty()) return null
    val names = dependents.joinToString(", ") { it.label ?: it.hostname }
    val subject = if (dependents.size == 1) "it" else "them"
    return "Can't delete ${host.label ?: host.hostname}: still used as a Jump Host by $names. Update $subject to connect directly (or through another server) first."
}

suspend fun deleteHostWithCleanup(
    host: HostEntity,
    hostDao: HostDao,
    credentialDao: CredentialDao,
): String? {
    val blockReason = hostDeleteBlockReason(host, hostDao.getProxyJumpDependents(host.id))
    if (blockReason != null) return blockReason
    hostDao.delete(host)
    deleteCredentialIfOrphaned(host.credentialId, host.id, hostDao, credentialDao)
    return null
}

/**
 * Deletes [credentialId] once no host other than [hostId] uses it, unless it is an SSH key.
 *
 * Two callers: deleting a host, and editing one onto a different credential, which used to leave the
 * old sealed password behind with no screen that lists it and nothing that would ever delete it.
 *
 * Other hosts can share a row (duplicating a host keeps its credential), so it is not always this
 * host's alone to delete. A key is a user-managed asset with its own screen: it may be registered
 * with GitHub or selected for forwarding, so it is never deleted from here. Keeping it is also what
 * stops a future agent key selection from dangling.
 */
suspend fun deleteCredentialIfOrphaned(
    credentialId: Long,
    hostId: Long,
    hostDao: HostDao,
    credentialDao: CredentialDao,
) {
    if (hostDao.countOtherHostsUsingCredential(credentialId, hostId) != 0) return
    credentialDao.getById(credentialId)
        ?.takeIf { !it.isSshKey() }
        ?.let { credentialDao.delete(it) }
}
