package xyz.frentzel.caret.core.db

import android.content.ContentValues
import android.database.Cursor

// Column helpers for the DAOs. Booleans are 0/1 integers, as Room stored them; ContentValues
// binds a Boolean that way itself.

internal fun Cursor.long(column: String): Long = getLong(getColumnIndexOrThrow(column))

internal fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))

internal fun Cursor.bool(column: String): Boolean = int(column) != 0

internal fun Cursor.string(column: String): String = getString(getColumnIndexOrThrow(column))

internal fun Cursor.longOrNull(column: String): Long? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getLong(it) }

internal fun Cursor.intOrNull(column: String): Int? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getInt(it) }

internal fun Cursor.stringOrNull(column: String): String? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getString(it) }

internal fun Cursor.blobOrNull(column: String): ByteArray? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getBlob(it) }

internal inline fun <T> Cursor.rows(read: Cursor.() -> T): List<T> =
    use { buildList { while (moveToNext()) add(read()) } }

internal inline fun <T> Cursor.firstOrNull(read: Cursor.() -> T): T? = use { if (moveToFirst()) read() else null }

internal fun ContentValues.putOrNull(column: String, value: Long?) =
    if (value == null) putNull(column) else put(column, value)

internal fun ContentValues.putOrNull(column: String, value: Int?) =
    if (value == null) putNull(column) else put(column, value)

internal fun ContentValues.putOrNull(column: String, value: String?) =
    if (value == null) putNull(column) else put(column, value)

internal fun ContentValues.putOrNull(column: String, value: ByteArray?) =
    if (value == null) putNull(column) else put(column, value)

internal fun idArg(id: Long) = arrayOf(id.toString())
