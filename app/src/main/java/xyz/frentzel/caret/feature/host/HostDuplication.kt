package xyz.frentzel.caret.feature.host

import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.HostEntity

/** The copy of [host] that "Duplicate" inserts: same connection settings, fresh usage history. */
fun duplicatedHost(host: HostEntity, now: Long): HostEntity =
    host.copy(
        id = 0,
        label = "${host.label ?: host.hostname} (copy)",
        lastConnectedAt = null,
        createdAt = now,
        connectCount = 0,
        position = null,
    )

suspend fun duplicateHost(host: HostEntity, hostDao: HostDao) {
    hostDao.insert(duplicatedHost(host, System.currentTimeMillis()))
}
