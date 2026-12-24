package xyz.frentzel.caret.core.db

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity

/** Temporary, with [convertToVersion2]: every version 1 layout becomes [CaretDatabase.SCHEMA], Keys and all. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
// Robolectric would otherwise install Conscrypt JVM-wide, ahead of the providers the sshj tests use.
@ConscryptMode(ConscryptMode.Mode.OFF)
class OneTimeConversionTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun v0_2_0() = converts(V0_2_0)

    @Test
    fun v0_9_2() = converts(V0_9_2)

    @Test
    fun v0_10_2() = converts(V0_10_2)

    private fun converts(layout: List<String>) = runBlocking {
        writeOldFile(layout)
        // Twice: the second start finds a converted file.
        repeat(2) {
            CaretDatabase(app, FILE).use { opened ->
                assertEquals(CREDENTIALS, opened.credentialDao.observeAll().first())
                assertEquals(HOSTS, opened.hostDao.observeAll().first())
                assertEquals(2, opened.readableDatabase.version)
                assertEquals(newInstall(), layoutOf(opened.readableDatabase))
            }
        }
        CaretDatabase(app, FILE).use { opened ->
            val saved = opened.hostDao.insert(HOSTS[0].copy(id = 0, hostname = "added"))
            assertEquals("added", opened.hostDao.getById(saved)!!.hostname)
        }
    }

    @Test
    fun anEmptyFile() = runBlocking {
        app.openOrCreateDatabase(FILE, 0, null).use { old ->
            V0_9_2.forEach(old::execSQL)
            old.version = 1
        }
        CaretDatabase(app, FILE).use { assertEquals(newInstall(), layoutOf(it.readableDatabase)) }
    }

    /** A dangling login key fails the copy back, after the old tables are gone: all of it is undone. */
    @Test
    fun aFailureLeavesTheFileAsItWas() {
        writeOldFile(V0_9_2)
        app.openOrCreateDatabase(FILE, 0, null).use { it.execSQL("UPDATE hosts SET credential_id = 999 WHERE id = 7") }
        fun content() = app.openOrCreateDatabase(FILE, 0, null).use { old ->
            listOf(old.version, layoutOf(old)) + listOf("credentials", "hosts", "host_groups", "host_agent_keys").map { table ->
                old.rows("SELECT * FROM $table")
            }
        }
        val before = content()
        assertThrows(SQLiteConstraintException::class.java) { CaretDatabase(app, FILE).use { it.writableDatabase } }
        assertEquals(before, content())
    }

    private fun writeOldFile(layout: List<String>) =
        app.openOrCreateDatabase(FILE, 0, null).use { old ->
            layout.forEach(old::execSQL)
            old.execSQL("INSERT INTO host_groups (id, name, color) VALUES (1, 'Work', 1)")
            old.execSQL(
                "INSERT INTO credentials (id, type, label, keystore_alias, secret_iv, secret_ciphertext, passphrase_iv, " +
                    "passphrase_ciphertext, public_key_text, certificate, confirm_each_signature, created_at) VALUES " +
                    "(3, 'PRIVATE_KEY', 'laptop', 'vault_default', x'0100FF', x'00FEFF80', x'02', x'0304', 'ssh-ed25519 A', 'cert A', 1, 30), " +
                    "(5, 'HARDWARE_KEY', NULL, 'ssh_1', NULL, NULL, NULL, NULL, 'ecdsa B', NULL, 0, 20), " +
                    "(9, 'PASSWORD', NULL, 'vault_biometric_windowed', x'05', x'06', NULL, NULL, NULL, NULL, 0, 10)",
            )
            // The jump host has the higher id, so the copy can't rely on the order of rows.
            old.execSQL(
                "INSERT INTO hosts (id, label, hostname, port, username, credential_id, group_id, color, " +
                    "agent_forwarding, last_connected_at, created_at) VALUES " +
                    "(4, 'a', 'a.example', 2222, 'u', 3, 1, -5, 1, 42, 1), (7, 'b', 'b.example', 22, 'v', 9, NULL, NULL, 0, NULL, 2)",
            )
            old.execSQL("UPDATE hosts SET proxy_jump_host_id = 7 WHERE id = 4")
            old.execSQL("INSERT INTO host_agent_keys (host_id, credential_id, position) VALUES (4, 5, 0), (4, 3, 1)")
            old.version = 1
        }

    private fun newInstall() = CaretDatabase(app, name = null).use { layoutOf(it.readableDatabase) }

    private fun layoutOf(db: SQLiteDatabase) =
        db.rows("SELECT type, name, sql FROM sqlite_master WHERE name != 'android_metadata' ORDER BY type, name")

    private fun SQLiteDatabase.rows(query: String): List<List<Any?>> =
        rawQuery(query, null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        (0 until c.columnCount).map {
                            if (c.getType(it) == android.database.Cursor.FIELD_TYPE_BLOB) c.getBlob(it).toList() else c.getString(it)
                        },
                    )
                }
            }
        }
}

private const val FILE = "old.db"

private val CREDENTIALS =
    listOf(
        CredentialEntity(
            id = 3, type = "PRIVATE_KEY", label = "laptop", keystoreAlias = "vault_default",
            secretIv = byteArrayOf(1, 0, -1), secretCiphertext = byteArrayOf(0, -2, -1, -128),
            passphraseIv = byteArrayOf(2), passphraseCiphertext = byteArrayOf(3, 4),
            publicKeyText = "ssh-ed25519 A", createdAt = 30, certificate = "cert A", confirmEachSignature = true,
        ),
        CredentialEntity(
            id = 5, type = "HARDWARE_KEY", label = null, keystoreAlias = "ssh_1", secretIv = null, secretCiphertext = null,
            passphraseIv = null, passphraseCiphertext = null, publicKeyText = "ecdsa B", createdAt = 20,
        ),
        CredentialEntity(
            id = 9, type = "PASSWORD", label = null, keystoreAlias = "vault_biometric_windowed",
            secretIv = byteArrayOf(5), secretCiphertext = byteArrayOf(6),
            passphraseIv = null, passphraseCiphertext = null, publicKeyText = null, createdAt = 10,
        ),
    )

private val HOSTS =
    listOf(
        HostEntity(
            id = 4, label = "a", hostname = "a.example", port = 2222, username = "u", credentialId = 3, createdAt = 1,
            proxyJumpHostId = 7, color = -5, agentForwarding = true, agentKeyIds = listOf(5, 3),
        ),
        HostEntity(id = 7, label = "b", hostname = "b.example", port = 22, username = "v", credentialId = 9, createdAt = 2),
    )

/** The schemas as they shipped; v0.5.0 to v0.9.2 share one. */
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

private const val FORWARDING = "agent_forwarding INTEGER NOT NULL DEFAULT 0 CHECK (agent_forwarding IN (0, 1)),"

/** v0.2.0 to v0.4.0. */
private val V0_2_0 =
    V0_9_2.map {
        it.replace(FORWARDING, "$FORWARDING resilient_session INTEGER NOT NULL DEFAULT 0 CHECK (resilient_session IN (0, 1)),")
    }

/** v0.10.0 to v0.10.2. */
private val V0_10_2 =
    V0_9_2.map {
        it.replace(
            "confirm_each_signature INTEGER",
            "signature_period_seconds INTEGER NOT NULL DEFAULT 0 CHECK (signature_period_seconds IN (0, 60, 300, 900, 3600)), " +
                "confirm_each_signature INTEGER",
        )
            .replace("connect_count INTEGER NOT NULL DEFAULT 0 CHECK (connect_count >= 0),", "allow_legacy_algorithms INTEGER NOT NULL DEFAULT 0 CHECK (allow_legacy_algorithms IN (0, 1)),")
            .replace(Regex("""(color|collapsed) (INTEGER[^\n]*),\s+position INTEGER"""), "$1 $2")
    }
