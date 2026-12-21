package xyz.frentzel.caret.core.db.dao

import android.content.ContentValues
import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.Flow
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.CaretDatabase.Companion.AGENT_KEYS
import xyz.frentzel.caret.core.db.CaretDatabase.Companion.HOSTS
import xyz.frentzel.caret.core.db.bool
import xyz.frentzel.caret.core.db.idArg
import xyz.frentzel.caret.core.db.int
import xyz.frentzel.caret.core.db.intOrNull
import xyz.frentzel.caret.core.db.long
import xyz.frentzel.caret.core.db.longOrNull
import xyz.frentzel.caret.core.db.putOrNull
import xyz.frentzel.caret.core.db.rows
import xyz.frentzel.caret.core.db.string
import xyz.frentzel.caret.core.db.stringOrNull
import xyz.frentzel.caret.core.db.entities.HostEntity

interface HostDao {
    /** By label, then hostname, case-insensitive. */
    fun observeAll(): Flow<List<HostEntity>>

    /** The [limit] most recently connected hosts, newest first. */
    fun observeRecents(limit: Int = 5): Flow<List<HostEntity>>

    suspend fun getById(id: Long): HostEntity?

    suspend fun insert(host: HostEntity): Long

    suspend fun update(host: HostEntity)

    /** Throws `SQLiteConstraintException` while another host jumps through this one (RESTRICT). Its
     *  agent key rows go with it. */
    suspend fun delete(host: HostEntity)

    /**
     * `proxy_jump_host_id` is `RESTRICT`, so deleting a host any of these depend on fails at the database
     * layer. The delete UI calls this first to turn that into a specific message.
     */
    suspend fun getProxyJumpDependents(hostId: Long): List<HostEntity>

    /**
     * A password is its host's own private row, but a key from the Keys tab can sign in to several
     * hosts. Deleting a host must only delete its credential when this returns 0,
     * or it pulls the key out from under whichever other host still points at it.
     */
    suspend fun countOtherHostsUsingCredential(credentialId: Long, excludeHostId: Long): Int

    /**
     * The authoritative in-use check for deleting a credential. An observed `observeAll()` list
     * starts empty and so answers "unused" for the first frames after the Keys screen is composed;
     * `credentialId` is a RESTRICT foreign key, so acting on that answer hits a raw
     * `SQLiteConstraintException` instead of a block message.
     */
    suspend fun countHostsUsingCredential(credentialId: Long): Int

    suspend fun touchLastConnected(id: Long, timestamp: Long)

    suspend fun countConnect(id: Long)

    suspend fun setPosition(id: Long, position: Int)

    /** All or nothing. */
    suspend fun setPositions(positions: Map<Long, Int>) {
        positions.forEach { (id, position) -> setPosition(id, position) }
    }
}

private const val BY_NAME = "ORDER BY label COLLATE NOCASE, hostname COLLATE NOCASE"

internal class SqliteHostDao(private val db: CaretDatabase) : HostDao {
    override fun observeAll(): Flow<List<HostEntity>> =
        db.observe(HOSTS, AGENT_KEYS) { it.hosts("SELECT * FROM hosts $BY_NAME") }

    override fun observeRecents(limit: Int): Flow<List<HostEntity>> =
        db.observe(HOSTS, AGENT_KEYS) {
            it.hosts(
                "SELECT * FROM hosts WHERE last_connected_at IS NOT NULL ORDER BY last_connected_at DESC LIMIT ?",
                limit.toString(),
            )
        }

    override suspend fun getById(id: Long): HostEntity? =
        db.read { it.hosts("SELECT * FROM hosts WHERE id = ?", id.toString()).firstOrNull() }

    override suspend fun insert(host: HostEntity): Long =
        db.write(HOSTS, AGENT_KEYS) { sql ->
            sql.insertOrThrow(HOSTS, null, host.toValues()).also { sql.replaceAgentKeys(it, host.agentKeyIds) }
        }

    override suspend fun update(host: HostEntity) {
        db.write(HOSTS, AGENT_KEYS) { sql ->
            if (sql.update(HOSTS, host.toValues(), "id = ?", idArg(host.id)) > 0) {
                sql.replaceAgentKeys(host.id, host.agentKeyIds)
            }
        }
    }

    override suspend fun delete(host: HostEntity) {
        db.write(HOSTS, AGENT_KEYS) { it.delete(HOSTS, "id = ?", idArg(host.id)) }
    }

    override suspend fun getProxyJumpDependents(hostId: Long): List<HostEntity> =
        db.read { it.hosts("SELECT * FROM hosts WHERE proxy_jump_host_id = ? $BY_NAME", hostId.toString()) }

    override suspend fun countOtherHostsUsingCredential(credentialId: Long, excludeHostId: Long): Int =
        db.read {
            DatabaseUtils.longForQuery(
                it,
                "SELECT COUNT(*) FROM hosts WHERE credential_id = ? AND id != ?",
                arrayOf(credentialId.toString(), excludeHostId.toString()),
            ).toInt()
        }

    override suspend fun countHostsUsingCredential(credentialId: Long): Int =
        db.read {
            DatabaseUtils.longForQuery(it, "SELECT COUNT(*) FROM hosts WHERE credential_id = ?", idArg(credentialId))
                .toInt()
        }

    override suspend fun touchLastConnected(id: Long, timestamp: Long) {
        db.write(HOSTS) {
            it.update(HOSTS, ContentValues().apply { put("last_connected_at", timestamp) }, "id = ?", idArg(id))
        }
    }

    override suspend fun countConnect(id: Long) {
        db.write(HOSTS) { it.execSQL("UPDATE hosts SET connect_count = connect_count + 1 WHERE id = ?", arrayOf(id)) }
    }

    override suspend fun setPosition(id: Long, position: Int) = setPositions(mapOf(id to position))

    override suspend fun setPositions(positions: Map<Long, Int>) {
        db.write(HOSTS) { sql ->
            positions.forEach { (id, position) ->
                sql.update(HOSTS, ContentValues().apply { put("position", position) }, "id = ?", idArg(id))
            }
        }
    }
}

/** Hosts from [query], each with its agent keys in their picked order. */
private fun SQLiteDatabase.hosts(query: String, vararg args: String): List<HostEntity> {
    val hosts = rawQuery(query, args).rows { toHost() }
    if (hosts.isEmpty()) return hosts
    val keys =
        rawQuery("SELECT host_id, credential_id FROM host_agent_keys ORDER BY host_id, position", null)
            .rows { long("host_id") to long("credential_id") }
            .groupBy({ it.first }, { it.second })
    return hosts.map { it.copy(agentKeyIds = keys[it.id].orEmpty()) }
}

/** Ids whose key no longer exists are skipped, not refused: a key deleted while editing fails closed. */
private fun SQLiteDatabase.replaceAgentKeys(hostId: Long, credentialIds: List<Long>) {
    delete(AGENT_KEYS, "host_id = ?", idArg(hostId))
    credentialIds.distinct().forEachIndexed { position, credentialId ->
        execSQL(
            "INSERT INTO host_agent_keys (host_id, credential_id, position) " +
                "SELECT ?, id, ? FROM credentials WHERE id = ?",
            arrayOf<Any>(hostId, position, credentialId),
        )
    }
}

private fun Cursor.toHost() =
    HostEntity(
        id = long("id"),
        label = stringOrNull("label"),
        hostname = string("hostname"),
        port = int("port"),
        username = string("username"),
        credentialId = long("credential_id"),
        lastConnectedAt = longOrNull("last_connected_at"),
        createdAt = long("created_at"),
        resilientSession = bool("resilient_session"),
        proxyJumpHostId = longOrNull("proxy_jump_host_id"),
        groupId = longOrNull("group_id"),
        color = intOrNull("color"),
        position = intOrNull("position"),
        connectCount = int("connect_count"),
        agentForwarding = bool("agent_forwarding"),
    )

/** [HostEntity.agentKeyIds] goes to `host_agent_keys`, not here. */
private fun HostEntity.toValues() =
    ContentValues().apply {
        if (id != 0L) put("id", id)
        putOrNull("label", label)
        put("hostname", hostname)
        put("port", port)
        put("username", username)
        put("credential_id", credentialId)
        putOrNull("last_connected_at", lastConnectedAt)
        put("created_at", createdAt)
        put("resilient_session", resilientSession)
        putOrNull("proxy_jump_host_id", proxyJumpHostId)
        putOrNull("group_id", groupId)
        putOrNull("color", color)
        putOrNull("position", position)
        put("connect_count", connectCount)
        put("agent_forwarding", agentForwarding)
    }
