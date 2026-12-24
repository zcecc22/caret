package xyz.frentzel.caret.feature.keys

import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.deleteHardwareKey

suspend fun deleteKey(key: CredentialEntity, credentialDao: CredentialDao) {
    credentialDao.delete(key)
    key.keystoreAlias?.takeIf { key.type == CredentialType.HARDWARE_KEY.name }?.let { runCatching { deleteHardwareKey(it) } }
}

/**
 * `null` when the delete may proceed, else a message naming the hosts using the key.
 *
 * `HostEntity.credentialId` is a `RESTRICT` foreign key, so the database would refuse with a raw
 * `SQLiteConstraintException`. A block, never a repair: reassigning or cascading would silently
 * change how those hosts authenticate.
 */
fun keyDeleteBlockReason(keyName: String, usedBy: List<HostEntity>): String? {
    if (usedBy.isEmpty()) return null
    val names = usedBy.joinToString(", ") { it.label ?: it.hostname }
    return "Can't delete $keyName: still used by $names. Switch the server's login to another Key first."
}

/**
 * The same block when only a count is to hand: the authoritative database re-check can say a key is
 * in use at a moment when the observed host list is still empty and so cannot name anything.
 */
fun keyDeleteBlockReason(keyName: String, usedByCount: Int): String? {
    if (usedByCount <= 0) return null
    val servers = if (usedByCount == 1) "server" else "servers"
    return "Can't delete $keyName: still used by $usedByCount $servers. Switch the server's login to another Key first."
}

/**
 * Never a block: a forwarding id that outlives its key fails closed, because it is simply not
 * offered at connect and its id is not reused while the app runs (`CaretDatabase.insertRow`).
 */
fun keyDeleteForwardingWarning(forwardedBy: List<HostEntity>): String? {
    if (forwardedBy.isEmpty()) return null
    val names = forwardedBy.joinToString(", ") { it.label ?: it.hostname }
    return "Forwarded to $names. They'll stop offering it."
}
