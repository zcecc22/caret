package xyz.frentzel.caret.core.db

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import xyz.frentzel.caret.core.crypto.SealedBox
import xyz.frentzel.caret.core.crypto.VaultCrypto

/** Temporary, with [convertToVersion2]: v0.9.2's file on Android's own SQLite, its Key still opening with the Keystore. */
@RunWith(AndroidJUnit4::class)
class OneTimeConversionDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun delete() {
        context.deleteDatabase(FILE)
    }

    @Test
    fun aSealedKeyStillOpens() = runBlocking {
        val vault = VaultCrypto()
        vault.ensureKey(VaultCrypto.ALIAS_DEFAULT, requireBiometric = false)
        val sealed = vault.seal(VaultCrypto.ALIAS_DEFAULT, "a Private Key".toByteArray())
        context.openOrCreateDatabase(FILE, 0, null).use { old ->
            V0_9_2.forEach(old::execSQL)
            old.execSQL(
                "INSERT INTO credentials (id, type, keystore_alias, secret_iv, secret_ciphertext, created_at) " +
                    "VALUES (3, 'PRIVATE_KEY', ?, ?, ?, 0)",
                arrayOf(VaultCrypto.ALIAS_DEFAULT, sealed.iv, sealed.ciphertext),
            )
            old.execSQL("INSERT INTO hosts (id, hostname, username, credential_id, created_at) VALUES (4, 'a', 'u', 3, 0), (7, 'b', 'u', 3, 0)")
            old.execSQL("UPDATE hosts SET proxy_jump_host_id = 7 WHERE id = 4")
            old.execSQL("INSERT INTO host_agent_keys (host_id, credential_id, position) VALUES (4, 3, 0)")
            old.version = 1
        }
        repeat(2) {
            CaretDatabase(context, FILE).use { opened ->
                val key = opened.credentialDao.observeAll().first().single()
                val box = SealedBox(key.secretIv!!, key.secretCiphertext!!)
                assertArrayEquals("a Private Key".toByteArray(), vault.open(key.keystoreAlias!!, box))
                val host = opened.hostDao.getById(4)!!
                assertEquals(Triple(3L, 7L, listOf(3L)), Triple(host.credentialId, host.proxyJumpHostId, host.agentKeyIds))
            }
        }
    }
}

private const val FILE = "conversion-test.db"

/** The schema as it shipped. */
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
