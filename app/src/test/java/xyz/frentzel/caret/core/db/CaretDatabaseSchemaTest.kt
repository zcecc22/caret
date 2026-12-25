package xyz.frentzel.caret.core.db

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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
        assertEquals(2, db.version)
        assertEquals(
            listOf("credentials", "host_agent_keys", "hosts"),
            // android_metadata is the framework's own (the locale).
            rows("SELECT name FROM sqlite_master WHERE type = 'table' AND name != 'android_metadata' ORDER BY name").map { it[0] },
        )
    }

    /** The layout is final. A change here needs a new [CaretDatabase.VERSION] and a conversion, or saved files crash. */
    @Test
    fun columns() {
        fun columns(table: String) = rows("SELECT name FROM pragma_table_info('$table') ORDER BY cid").map { it[0] }
        assertEquals(
            listOf(
                "id", "type", "label", "keystore_alias", "secret_iv", "secret_ciphertext", "passphrase_iv",
                "passphrase_ciphertext", "public_key_text", "certificate", "confirm_each_signature",
                "created_at",
            ),
            columns("credentials"),
        )
        assertEquals(
            listOf(
                "id", "label", "hostname", "port", "username", "credential_id", "proxy_jump_host_id", "color",
                "agent_forwarding", "allow_legacy_algorithms", "created_at",
            ),
            columns("hosts"),
        )
        assertEquals(listOf("host_id", "credential_id", "position"), columns("host_agent_keys"))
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

    /** What v0.12.0 to v0.15.0 created: `signature_period_seconds` is still in the file, and nothing uses it. */
    @Test
    fun `a file with the removed column works as it is`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("old.db").also { it.parentFile!!.mkdirs() }, null).use { old ->
            CaretDatabase.SCHEMA.map {
                it.replace(
                    "created_at INTEGER NOT NULL",
                    if ("CREATE TABLE credentials" in it) {
                        "signature_period_seconds INTEGER NOT NULL DEFAULT 0 " +
                            "CHECK (signature_period_seconds IN (0, 60, 300, 900, 3600)),\ncreated_at INTEGER NOT NULL"
                    } else {
                        "created_at INTEGER NOT NULL"
                    },
                )
            }.forEach(old::execSQL)
            old.execSQL(
                "INSERT INTO credentials (type, label, keystore_alias, secret_iv, secret_ciphertext, public_key_text, " +
                    "confirm_each_signature, signature_period_seconds, created_at) " +
                    "VALUES ('PRIVATE_KEY', 'laptop', 'vault_default', x'0102', x'030405', 'ssh-ed25519 AAAA', 1, 300, 7)",
            )
            old.version = 2
        }
        CaretDatabase(context, "old.db").use { database ->
            val dao = database.credentialDao
            val key = dao.getById(1)!!
            assertEquals(listOf("laptop", "vault_default", true, 7L), listOf(key.label, key.keystoreAlias, key.confirmEachSignature, key.createdAt))
            assertEquals(listOf<Byte>(1, 2) to listOf<Byte>(3, 4, 5), key.secretIv!!.toList() to key.secretCiphertext!!.toList())
            dao.setLabel(1, "phone")
            dao.setConfirmEachSignature(1, false)
            assertEquals(key.copy(label = "phone", confirmEachSignature = false), dao.getById(1))
            val added = dao.insert(key.copy(id = 0, label = "new"))
            dao.update(key.copy(id = added, label = "newer"))
            assertEquals("newer", dao.getById(added)!!.label)
            dao.delete(dao.getById(added)!!)
            assertEquals(listOf("phone"), dao.observeAll().first().map { it.label })
        }
    }
}
