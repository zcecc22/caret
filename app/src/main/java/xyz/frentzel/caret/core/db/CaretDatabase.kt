package xyz.frentzel.caret.core.db

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.dao.SqliteCredentialDao
import xyz.frentzel.caret.core.db.dao.SqliteHostDao
import xyz.frentzel.caret.core.db.entities.SignatureConfirmation

/**
 * The hosts and credentials database, on the platform's SQLite, in the layout [SCHEMA].
 *
 * Integrity lives in the schema: foreign keys (a host's login key and jump host are `RESTRICT`, its
 * agent keys `CASCADE`), `CHECK`s on booleans, enums and ports, and defaults. The file holds the
 * credential vault, so nothing here deletes it or drops a table.
 *
 * @param name null for an in-memory database (tests).
 */
class CaretDatabase(context: Context, name: String? = DATABASE_NAME) :
    SQLiteOpenHelper(context, name, null, VERSION) {

    // Foreign keys are off by default in SQLite. WAL lets the UI's reads run beside a write.
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        SCHEMA.forEach(db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        throw IllegalStateException("No migration from schema $oldVersion to $newVersion")

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        throw IllegalStateException("Schema $oldVersion is newer than this app's $newVersion")

    val hostDao: HostDao by lazy { SqliteHostDao(this) }
    val credentialDao: CredentialDao by lazy { SqliteCredentialDao(this) }

    // One counter per table, bumped after each committed write: the observe() flows re-query on it.
    private val tableVersions = TABLES.associateWith { MutableStateFlow(0L) }

    private fun versionOf(table: String) =
        tableVersions[table] ?: throw IllegalArgumentException("Unknown table $table")

    /** Emits [query]'s result now and again after every committed write to any of [tables]. */
    internal fun <T> observe(vararg tables: String, query: (SQLiteDatabase) -> T): Flow<T> =
        combine(tables.map(::versionOf)) { }.map { query(readableDatabase) }.flowOn(Dispatchers.IO)

    internal suspend fun <T> read(query: (SQLiteDatabase) -> T): T =
        withContext(Dispatchers.IO) { query(readableDatabase) }

    /** Runs [block] in one transaction, then wakes the observers of [tables]. */
    internal suspend fun <T> write(vararg tables: String, block: (SQLiteDatabase) -> T): T =
        withContext(Dispatchers.IO) {
            val db = writableDatabase
            db.beginTransaction()
            val result =
                try {
                    block(db).also { db.setTransactionSuccessful() }
                } finally {
                    db.endTransaction()
                }
            tables.forEach { versionOf(it).value++ }
            result
        }

    // The highest id deleted from each table since the app started.
    private val deletedIds = ConcurrentHashMap<String, Long>()

    /**
     * Inserts [values] into [table] and returns the row's id. SQLite gives a new row the id of a
     * deleted last one, but an open Session outlives its deleted server and still names it by id: a
     * new server would inherit the Session. So an id deleted since the app started is not used again.
     * Nothing outside the database keeps an id for longer than that.
     */
    internal fun insertRow(db: SQLiteDatabase, table: String, values: ContentValues): Long {
        val deleted = deletedIds[table]
        if (deleted != null && !values.containsKey("id")) {
            val last = DatabaseUtils.longForQuery(db, "SELECT COALESCE(MAX(id), 0) FROM $table", null)
            values.put("id", maxOf(last, deleted) + 1)
        }
        return db.insertOrThrow(table, null, values)
    }

    /** Deletes row [id] of [table], whose id [insertRow] then leaves alone. */
    internal fun deleteRow(db: SQLiteDatabase, table: String, id: Long) {
        db.delete(table, "id = ?", idArg(id))
        deletedIds.merge(table, id, ::maxOf)
    }

    companion object {
        const val DATABASE_NAME = "caret.db"
        const val VERSION = 2

        internal const val HOSTS = "hosts"
        internal const val CREDENTIALS = "credentials"
        internal const val AGENT_KEYS = "host_agent_keys"
        private val TABLES = listOf(HOSTS, CREDENTIALS, AGENT_KEYS)

        private fun bool(column: String) = "$column INTEGER NOT NULL DEFAULT 0 CHECK ($column IN (0, 1))"

        internal val SCHEMA =
            listOf(
                """
                CREATE TABLE credentials (
                    id INTEGER PRIMARY KEY,
                    type TEXT NOT NULL CHECK (type IN (${CredentialType.entries.joinToString { "'${it.name}'" }})),
                    label TEXT,
                    keystore_alias TEXT,
                    secret_iv BLOB,
                    secret_ciphertext BLOB,
                    passphrase_iv BLOB,
                    passphrase_ciphertext BLOB,
                    public_key_text TEXT,
                    certificate TEXT,
                    ${bool("confirm_each_signature")},
                    signature_period_seconds INTEGER NOT NULL DEFAULT 0
                        CHECK (signature_period_seconds IN (${SignatureConfirmation.PERIODS.joinToString()})),
                    created_at INTEGER NOT NULL
                )
                """,
                """
                CREATE TABLE hosts (
                    id INTEGER PRIMARY KEY,
                    label TEXT,
                    hostname TEXT NOT NULL,
                    port INTEGER NOT NULL DEFAULT 22 CHECK (port BETWEEN 1 AND 65535),
                    username TEXT NOT NULL,
                    credential_id INTEGER NOT NULL REFERENCES credentials (id) ON DELETE RESTRICT,
                    proxy_jump_host_id INTEGER REFERENCES hosts (id) ON DELETE RESTRICT,
                    color INTEGER,
                    ${bool("agent_forwarding")},
                    ${bool("allow_legacy_algorithms")},
                    created_at INTEGER NOT NULL
                )
                """,
                "CREATE INDEX hosts_credential_id ON hosts (credential_id)",
                "CREATE INDEX hosts_proxy_jump_host_id ON hosts (proxy_jump_host_id)",
                """
                CREATE TABLE host_agent_keys (
                    host_id INTEGER NOT NULL REFERENCES hosts (id) ON DELETE CASCADE,
                    credential_id INTEGER NOT NULL REFERENCES credentials (id) ON DELETE CASCADE,
                    position INTEGER NOT NULL,
                    PRIMARY KEY (host_id, credential_id)
                ) WITHOUT ROWID
                """,
                "CREATE INDEX host_agent_keys_credential_id ON host_agent_keys (credential_id)",
            ).map { it.trimIndent() }
    }
}
