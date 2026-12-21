package xyz.frentzel.caret.core.db.dao

import android.content.ContentValues
import android.database.Cursor
import kotlinx.coroutines.flow.Flow
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.CaretDatabase.Companion.GROUPS
import xyz.frentzel.caret.core.db.CaretDatabase.Companion.HOSTS
import xyz.frentzel.caret.core.db.bool
import xyz.frentzel.caret.core.db.idArg
import xyz.frentzel.caret.core.db.int
import xyz.frentzel.caret.core.db.intOrNull
import xyz.frentzel.caret.core.db.long
import xyz.frentzel.caret.core.db.putOrNull
import xyz.frentzel.caret.core.db.rows
import xyz.frentzel.caret.core.db.string
import xyz.frentzel.caret.core.db.entities.GroupEntity

interface GroupDao {
    /** By name, case-insensitive. */
    fun observeAll(): Flow<List<GroupEntity>>

    suspend fun insert(group: GroupEntity): Long

    suspend fun update(group: GroupEntity)

    /** Its hosts become ungrouped (`ON DELETE SET NULL`). */
    suspend fun delete(group: GroupEntity)

    suspend fun setPosition(id: Long, position: Int)

    /** All or nothing. */
    suspend fun setPositions(positions: Map<Long, Int>) {
        positions.forEach { (id, position) -> setPosition(id, position) }
    }
}

internal class SqliteGroupDao(private val db: CaretDatabase) : GroupDao {
    override fun observeAll(): Flow<List<GroupEntity>> =
        db.observe(GROUPS) {
            it.rawQuery("SELECT * FROM host_groups ORDER BY name COLLATE NOCASE", null).rows { toGroup() }
        }

    override suspend fun insert(group: GroupEntity): Long =
        db.write(GROUPS) { it.insertOrThrow(GROUPS, null, group.toValues()) }

    override suspend fun update(group: GroupEntity) {
        db.write(GROUPS) { it.update(GROUPS, group.toValues(), "id = ?", idArg(group.id)) }
    }

    override suspend fun delete(group: GroupEntity) {
        db.write(GROUPS, HOSTS) { it.delete(GROUPS, "id = ?", idArg(group.id)) }
    }

    override suspend fun setPosition(id: Long, position: Int) = setPositions(mapOf(id to position))

    override suspend fun setPositions(positions: Map<Long, Int>) {
        db.write(GROUPS) { sql ->
            positions.forEach { (id, position) ->
                sql.update(GROUPS, ContentValues().apply { put("position", position) }, "id = ?", idArg(id))
            }
        }
    }
}

private fun Cursor.toGroup() =
    GroupEntity(
        id = long("id"),
        name = string("name"),
        color = int("color"),
        collapsed = bool("collapsed"),
        position = intOrNull("position"),
    )

private fun GroupEntity.toValues() =
    ContentValues().apply {
        if (id != 0L) put("id", id)
        put("name", name)
        put("color", color)
        put("collapsed", collapsed)
        putOrNull("position", position)
    }
