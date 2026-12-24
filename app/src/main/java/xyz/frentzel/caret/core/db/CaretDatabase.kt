package xyz.frentzel.caret.core.db

import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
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
 * The hosts and credentials database, on the platform's SQLite. [SCHEMA] is version 1.
 *
 * Integrity lives in the schema: foreign keys (a host's login key and jump host are `RESTRICT`, its
 * agent keys `CASCADE`), `CHECK`s on booleans, enums and ports, and
 * defaults. While Caret is 0.x, a schema change edits version 1 in place, and a new column also goes
 * into [ADDED_COLUMNS], so files saved before it still open; from 1.0, it bumps [VERSION], adds an
 * [onUpgrade] step and a test that upgrades a file from the version before. Nothing here ever drops
 * a table or deletes the file: that would destroy the credential vault. So a file made by v0.10.2 or
 * before keeps its `host_groups` table and `hosts.group_id`, from when servers had groups; nothing
 * reads or writes them.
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

    // v0.10.0 added columns without a new version, so a file from v0.2.0 to v0.9.2 crashed the app.
    override fun onOpen(db: SQLiteDatabase) {
        if (db.isReadOnly) return
        db.transaction {
            for ((table, column, definition) in ADDED_COLUMNS) {
                val present =
                    DatabaseUtils.longForQuery(
                        this,
                        "SELECT COUNT(*) FROM pragma_table_info(?) WHERE name = ?",
                        arrayOf(table, column),
                    ) > 0
                if (!present) execSQL("ALTER TABLE $table ADD COLUMN $definition")
            }
        }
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

    companion object {
        const val DATABASE_NAME = "caret.db"
        const val VERSION = 1

        internal const val HOSTS = "hosts"
        internal const val CREDENTIALS = "credentials"
        internal const val AGENT_KEYS = "host_agent_keys"
        private val TABLES = listOf(HOSTS, CREDENTIALS, AGENT_KEYS)

        private fun bool(column: String) = "$column INTEGER NOT NULL DEFAULT 0 CHECK ($column IN (0, 1))"

        private val SIGNATURE_PERIOD =
            "signature_period_seconds INTEGER NOT NULL DEFAULT 0 " +
                "CHECK (signature_period_seconds IN (${SignatureConfirmation.PERIODS.joinToString()}))"
        private val ALLOW_LEGACY = bool("allow_legacy_algorithms")

        /** Table, column, definition: columns [SCHEMA] gained since v0.2.0, added to older files in [onOpen]. */
        private val ADDED_COLUMNS =
            listOf(
                Triple(CREDENTIALS, "signature_period_seconds", SIGNATURE_PERIOD),
                Triple(HOSTS, "allow_legacy_algorithms", ALLOW_LEGACY),
            )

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
                    $SIGNATURE_PERIOD,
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
                    $ALLOW_LEGACY,
                    last_connected_at INTEGER,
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
