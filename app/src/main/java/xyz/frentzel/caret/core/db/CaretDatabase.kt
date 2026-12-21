package xyz.frentzel.caret.core.db

import androidx.room.Database
import androidx.room.RoomDatabase
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.GroupDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity

/**
 * The schema JSON this exports (under `app/schemas/`, via `room.schemaLocation`) is committed, and
 * every version bump after 1.0 ships a tested migration. `fallbackToDestructiveMigration` is never
 * used: it would wipe the credential vault.
 */
@Database(
    entities = [
        HostEntity::class,
        CredentialEntity::class,
        GroupEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class CaretDatabase : RoomDatabase() {
    abstract fun hostDao(): HostDao

    abstract fun credentialDao(): CredentialDao

    abstract fun groupDao(): GroupDao

    companion object {
        const val DATABASE_NAME = "caret.db"
    }
}
