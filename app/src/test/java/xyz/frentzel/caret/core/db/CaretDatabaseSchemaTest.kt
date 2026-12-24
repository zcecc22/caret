package xyz.frentzel.caret.core.db

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** What [CaretDatabase.SCHEMA] promises: keys, delete rules, checks and defaults, enforced by SQLite. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
// Robolectric would otherwise install Conscrypt JVM-wide, ahead of the providers the sshj tests use.
@ConscryptMode(ConscryptMode.Mode.OFF)
class CaretDatabaseSchemaTest {
    private val helper = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)
    private val db: SQLiteDatabase = helper.writableDatabase

    @After
    fun close() = helper.close()

    private fun rows(query: String): List<List<String?>> =
        db.rawQuery(query, null).use { c ->
            buildList { while (c.moveToNext()) add((0 until c.columnCount).map { c.getString(it) }) }
        }

    private fun insert(table: String, vararg values: Pair<String, Any?>): Long =
        db.insertOrThrow(
            table,
            null,
            ContentValues().apply {
                values.forEach { (column, value) ->
                    when (value) {
                        null -> putNull(column)
                        is Long -> put(column, value)
                        is Int -> put(column, value)
                        else -> put(column, value.toString())
                    }
                }
            },
        )

    private fun credential(type: String = "PASSWORD") = insert("credentials", "type" to type, "created_at" to 0L)

    private fun host(credentialId: Long, vararg extra: Pair<String, Any?>) =
        insert(
            "hosts",
            "hostname" to "h", "username" to "u", "credential_id" to credentialId, "created_at" to 0L, *extra,
        )

    @Test
    fun tablesAndVersion() {
        assertEquals(1, db.version)
        assertEquals(
            listOf("credentials", "host_agent_keys", "hosts"),
            // android_metadata is the framework's own (the locale).
            rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name != 'android_metadata' ORDER BY name").map { it[0] },
        )
    }

    /** v0.10.0 had server groups, in the same version 1: its file still opens, and still saves. */
    @Test
    fun aFileWithGroupsStillWorks() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("groups.db", 0, null).use { old ->
            old.execSQL("CREATE TABLE host_groups (id INTEGER PRIMARY KEY, name TEXT NOT NULL, color INTEGER NOT NULL, collapsed INTEGER NOT NULL DEFAULT 0)")
            CaretDatabase.SCHEMA.forEach {
                old.execSQL(it.replace(" color INTEGER,", " group_id INTEGER REFERENCES host_groups (id) ON DELETE SET NULL, color INTEGER,"))
            }
            old.execSQL("CREATE INDEX hosts_group_id ON hosts (group_id)")
            old.execSQL("INSERT INTO host_groups (id, name, color) VALUES (1, 'Work', 1)")
            old.execSQL("INSERT INTO credentials (id, type, created_at) VALUES (1, 'PASSWORD', 0)")
            old.execSQL("INSERT INTO hosts (id, hostname, username, credential_id, group_id, created_at) VALUES (1, 'h', 'u', 1, 1, 0)")
            old.version = 1
        }
        CaretDatabase(app, "groups.db").use { opened ->
            val saved = opened.hostDao.observeAll().first().single()
            opened.hostDao.update(saved.copy(hostname = "renamed"))
            opened.hostDao.insert(saved.copy(id = 0, hostname = "added"))
            assertEquals(listOf("added", "renamed"), opened.hostDao.observeAll().first().map { it.hostname })
            opened.hostDao.delete(saved)
            assertEquals(listOf("added"), opened.hostDao.observeAll().first().map { it.hostname })
        }
    }

    /** Before v0.11.0 a connection was dated. Nothing reads the column now; a file with dates still opens and saves. */
    @Test
    fun aFileWithLastConnectedTimesStillWorks() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("dated.db", 0, null).use { old ->
            CaretDatabase.SCHEMA.forEach(old::execSQL)
            old.execSQL("INSERT INTO credentials (id, type, created_at) VALUES (1, 'PASSWORD', 0)")
            old.execSQL("INSERT INTO hosts (id, hostname, username, credential_id, last_connected_at, created_at) VALUES (1, 'h', 'u', 1, 42, 0)")
            old.version = 1
        }
        CaretDatabase(app, "dated.db").use { opened ->
            val saved = opened.hostDao.observeAll().first().single()
            opened.hostDao.update(saved.copy(hostname = "renamed"))
            assertEquals("renamed", opened.hostDao.getById(1)!!.hostname)
        }
    }

    /** v0.10.0 added columns to version 1, and crashed on every file from v0.2.0 to v0.9.2 with a server in it. */
    @Test
    fun aFileFromBeforeV0100KeepsItsServersAndKeys() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        app.openOrCreateDatabase("old.db", 0, null).use { old ->
            V0_9_2.forEach(old::execSQL)
            old.execSQL("INSERT INTO credentials (id, type, label, secret_iv, secret_ciphertext, created_at) VALUES (1, 'PRIVATE_KEY', 'k', x'0102', x'030405', 7)")
            old.execSQL("INSERT INTO hosts (id, hostname, username, credential_id, created_at) VALUES (1, 'h', 'u', 1, 0)")
            old.execSQL("INSERT INTO host_agent_keys (host_id, credential_id, position) VALUES (1, 1, 0)")
            old.version = 1
        }
        // Twice: the second start finds the columns already there.
        repeat(2) {
            CaretDatabase(app, "old.db").use { opened ->
                val key = opened.credentialDao.observeAll().first().single()
                assertEquals("k", key.label)
                assertArrayEquals(byteArrayOf(1, 2), key.secretIv)
                assertArrayEquals(byteArrayOf(3, 4, 5), key.secretCiphertext)
                assertEquals(0, key.signaturePeriodSeconds)
                val host = opened.hostDao.observeAll().first().single()
                assertEquals(listOf(1L), host.agentKeyIds)
                opened.hostDao.update(host.copy(allowLegacyAlgorithms = true))
                assertEquals(true, opened.hostDao.getById(1)!!.allowLegacyAlgorithms)
            }
        }
    }

    @Test
    fun foreignKeysAndTheirDeleteRules() {
        // Column, referenced table, on delete; a bare PRAGMA through rawQuery comes back empty.
        fun keys(table: String) =
            rows("SELECT \"from\", \"table\", on_delete FROM pragma_foreign_key_list('$table') ORDER BY \"from\"")
        assertEquals(
            listOf(
                listOf("credential_id", "credentials", "RESTRICT"),
                listOf("proxy_jump_host_id", "hosts", "RESTRICT"),
            ),
            keys("hosts"),
        )
        assertEquals(
            listOf(listOf("credential_id", "credentials", "CASCADE"), listOf("host_id", "hosts", "CASCADE")),
            keys("host_agent_keys"),
        )
        assertEquals(listOf(listOf("1")), rows("SELECT foreign_keys FROM pragma_foreign_keys"))
    }

    @Test
    fun everyForeignKeyColumnIsIndexed() {
        val indexed =
            rows(
                "SELECT m.name, i.name FROM sqlite_master m, pragma_index_list(m.name) l, " +
                    "pragma_index_info(l.name) i WHERE m.type = 'table'",
            ).map { it[0] to it[1] }.toSet()
        for (table in listOf("hosts", "host_agent_keys")) {
            for (column in rows("SELECT \"from\" FROM pragma_foreign_key_list('$table')").map { it[0]!! }) {
                val leading = table == "host_agent_keys" && column == "host_id" // the primary key's first column
                assertEquals("$table.$column", true, leading || (table to column) in indexed)
            }
        }
    }

    @Test
    fun defaults() {
        val id = host(credential())
        assertEquals(
            listOf(listOf("22", "0", "0")),
            rows("SELECT port, agent_forwarding, allow_legacy_algorithms FROM hosts WHERE id = $id"),
        )
    }

    @Test
    fun checksRejectWhatTheAppNeverWrites() {
        val credentialId = credential()
        assertThrows(SQLiteConstraintException::class.java) { credential(type = "SMARTCARD") }
        assertThrows(SQLiteConstraintException::class.java) {
            insert("credentials", "type" to "PRIVATE_KEY", "created_at" to 0L, "signature_period_seconds" to 120)
        }
        assertThrows(SQLiteConstraintException::class.java) { host(credentialId, "port" to 0) }
        assertThrows(SQLiteConstraintException::class.java) { host(credentialId, "port" to 65536) }
        assertThrows(SQLiteConstraintException::class.java) { host(credentialId, "agent_forwarding" to 2) }
        assertThrows(SQLiteConstraintException::class.java) { host(credentialId, "allow_legacy_algorithms" to 2) }
        assertThrows(SQLiteConstraintException::class.java) { host(credentialId = 999) }
    }

    @Test
    fun everyCredentialTypeIsAllowed() {
        for (type in xyz.frentzel.caret.core.crypto.CredentialType.entries) credential(type.name)
        assertEquals(listOf(listOf("4")), rows("SELECT COUNT(*) FROM credentials"))
    }

    private companion object {
        /** v0.9.2's schema, as it shipped. */
        private val V0_9_2 =
            listOf(
                """
                CREATE TABLE credentials (
                    id INTEGER PRIMARY KEY,
                    type TEXT NOT NULL CHECK (type IN ('PASSWORD', 'PRIVATE_KEY', 'KEYBOARD_INTERACTIVE', 'HARDWARE_KEY')),
                    label TEXT,
                    keystore_alias TEXT,
                    secret_iv BLOB,
                    secret_ciphertext BLOB,
                    passphrase_iv BLOB,
                    passphrase_ciphertext BLOB,
                    public_key_text TEXT,
                    certificate TEXT,
                    confirm_each_signature INTEGER NOT NULL DEFAULT 0 CHECK (confirm_each_signature IN (0, 1)),
                    created_at INTEGER NOT NULL
                )
                """,
                """
                CREATE TABLE host_groups (
                    id INTEGER PRIMARY KEY,
                    name TEXT NOT NULL,
                    color INTEGER NOT NULL,
                    collapsed INTEGER NOT NULL DEFAULT 0 CHECK (collapsed IN (0, 1)),
                    position INTEGER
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
                    group_id INTEGER REFERENCES host_groups (id) ON DELETE SET NULL,
                    color INTEGER,
                    position INTEGER,
                    agent_forwarding INTEGER NOT NULL DEFAULT 0 CHECK (agent_forwarding IN (0, 1)),
                    connect_count INTEGER NOT NULL DEFAULT 0 CHECK (connect_count >= 0),
                    last_connected_at INTEGER,
                    created_at INTEGER NOT NULL
                )
                """,
                "CREATE INDEX hosts_credential_id ON hosts (credential_id)",
                "CREATE INDEX hosts_proxy_jump_host_id ON hosts (proxy_jump_host_id)",
                "CREATE INDEX hosts_group_id ON hosts (group_id)",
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
