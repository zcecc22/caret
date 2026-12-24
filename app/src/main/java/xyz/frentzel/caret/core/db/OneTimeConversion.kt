package xyz.frentzel.caret.core.db

import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase

// Temporary: for the one install with a version 1 file. Delete this file, its call in CaretDatabase,
// its tests and its exception in tools/check-invariants.sh in the release after v0.11.0.

/** Each table with the columns that every version 1 file has, v0.2.0 to v0.10.2; parents first. */
private val COPIED =
    listOf(
        "credentials" to
            "id, type, label, keystore_alias, secret_iv, secret_ciphertext, passphrase_iv, " +
            "passphrase_ciphertext, public_key_text, certificate, confirm_each_signature, created_at",
        "hosts" to
            "id, label, hostname, port, username, credential_id, proxy_jump_host_id, color, " +
            "agent_forwarding, created_at",
        "host_agent_keys" to "host_id, credential_id, position",
    )

/**
 * Rebuilds a version 1 file as [CaretDatabase.SCHEMA], every row with its id and its sealed bytes as
 * they are. v0.10.0's two newer columns start at their defaults: that version added them without a
 * new version number, so a file may or may not have them. Must run in a transaction: a mismatch
 * throws, which rolls everything back.
 */
internal fun convertToVersion2(db: SQLiteDatabase) {
    for ((table, columns) in COPIED) db.execSQL("CREATE TEMP TABLE copied_$table AS SELECT $columns FROM $table")

    db.execSQL("DROP TABLE host_agent_keys")
    // Jump hosts are RESTRICT, and dropping a table deletes its rows first.
    db.execSQL("UPDATE hosts SET proxy_jump_host_id = NULL")
    db.execSQL("DROP TABLE hosts")
    db.execSQL("DROP TABLE IF EXISTS host_groups")
    db.execSQL("DROP TABLE credentials")

    CaretDatabase.SCHEMA.forEach(db::execSQL)
    for ((table, columns) in COPIED) {
        db.execSQL("INSERT INTO $table ($columns) SELECT $columns FROM copied_$table")
        val copied = DatabaseUtils.queryNumEntries(db, "copied_$table")
        val converted = DatabaseUtils.queryNumEntries(db, table)
        check(copied == converted) { "$table: $converted of $copied rows converted" }
        db.execSQL("DROP TABLE copied_$table")
    }
    val dangling = DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM pragma_foreign_key_check", null)
    check(dangling == 0L) { "$dangling dangling references after the conversion" }
}
