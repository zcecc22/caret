package xyz.frentzel.caret.core.db.dao

import xyz.frentzel.caret.core.db.entities.SignatureConfirmation
import android.content.ContentValues
import android.database.Cursor
import kotlinx.coroutines.flow.Flow
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.CaretDatabase.Companion.AGENT_KEYS
import xyz.frentzel.caret.core.db.CaretDatabase.Companion.CREDENTIALS
import xyz.frentzel.caret.core.db.blobOrNull
import xyz.frentzel.caret.core.db.bool
import xyz.frentzel.caret.core.db.int
import xyz.frentzel.caret.core.db.firstOrNull
import xyz.frentzel.caret.core.db.idArg
import xyz.frentzel.caret.core.db.long
import xyz.frentzel.caret.core.db.putOrNull
import xyz.frentzel.caret.core.db.rows
import xyz.frentzel.caret.core.db.string
import xyz.frentzel.caret.core.db.stringOrNull
import xyz.frentzel.caret.core.db.entities.CredentialEntity

interface CredentialDao {
    suspend fun getById(id: Long): CredentialEntity?

    /** Newest first. */
    fun observeAll(): Flow<List<CredentialEntity>>

    suspend fun insert(credential: CredentialEntity): Long

    /** In place: a re-insert would change the id and break every host pointing at it. */
    suspend fun update(credential: CredentialEntity)

    /** Throws `SQLiteConstraintException` while a host signs in with it (RESTRICT). */
    suspend fun delete(credential: CredentialEntity)

    /** Column-targeted, not a read-modify-write [update]: leaves the sealed fields structurally untouched and can't race a concurrent reseal onto them. */
    suspend fun setCertificate(id: Long, certificate: String?)

    /** Column-targeted for the same reason as [setCertificate]: renaming a key must never write back a stale copy of the other columns. */
    suspend fun setLabel(id: Long, label: String?)

    suspend fun setSignatureConfirmation(id: Long, confirmation: SignatureConfirmation)
}

internal class SqliteCredentialDao(private val db: CaretDatabase) : CredentialDao {
    override suspend fun getById(id: Long): CredentialEntity? =
        db.read { it.rawQuery("SELECT * FROM credentials WHERE id = ?", idArg(id)).firstOrNull { toCredential() } }

    override fun observeAll(): Flow<List<CredentialEntity>> =
        db.observe(CREDENTIALS) {
            it.rawQuery("SELECT * FROM credentials ORDER BY created_at DESC", null).rows { toCredential() }
        }

    override suspend fun insert(credential: CredentialEntity): Long =
        db.write(CREDENTIALS) { it.insertOrThrow(CREDENTIALS, null, credential.toValues()) }

    override suspend fun update(credential: CredentialEntity) {
        db.write(CREDENTIALS) { it.update(CREDENTIALS, credential.toValues(), "id = ?", idArg(credential.id)) }
    }

    override suspend fun setCertificate(id: Long, certificate: String?) =
        setColumn(id, ContentValues().apply { putOrNull("certificate", certificate) })

    override suspend fun setLabel(id: Long, label: String?) =
        setColumn(id, ContentValues().apply { putOrNull("label", label) })

    override suspend fun setSignatureConfirmation(id: Long, confirmation: SignatureConfirmation) =
        setColumn(id, ContentValues().apply {
            put("confirm_each_signature", confirmation.confirms)
            put("signature_period_seconds", confirmation.periodSeconds)
        })

    // Cascades to the hosts' agent key lists.
    override suspend fun delete(credential: CredentialEntity) {
        db.write(CREDENTIALS, AGENT_KEYS) { it.delete(CREDENTIALS, "id = ?", idArg(credential.id)) }
    }

    private suspend fun setColumn(id: Long, values: ContentValues) {
        db.write(CREDENTIALS) { it.update(CREDENTIALS, values, "id = ?", idArg(id)) }
    }
}

private fun Cursor.toCredential() =
    CredentialEntity(
        id = long("id"),
        type = string("type"),
        label = stringOrNull("label"),
        keystoreAlias = stringOrNull("keystore_alias"),
        secretIv = blobOrNull("secret_iv"),
        secretCiphertext = blobOrNull("secret_ciphertext"),
        passphraseIv = blobOrNull("passphrase_iv"),
        passphraseCiphertext = blobOrNull("passphrase_ciphertext"),
        publicKeyText = stringOrNull("public_key_text"),
        createdAt = long("created_at"),
        certificate = stringOrNull("certificate"),
        confirmEachSignature = bool("confirm_each_signature"),
        signaturePeriodSeconds = int("signature_period_seconds"),
    )

/** An id of 0 is left out, so SQLite assigns the rowid. */
private fun CredentialEntity.toValues() =
    ContentValues().apply {
        if (id != 0L) put("id", id)
        put("type", type)
        putOrNull("label", label)
        putOrNull("keystore_alias", keystoreAlias)
        putOrNull("secret_iv", secretIv)
        putOrNull("secret_ciphertext", secretCiphertext)
        putOrNull("passphrase_iv", passphraseIv)
        putOrNull("passphrase_ciphertext", passphraseCiphertext)
        putOrNull("public_key_text", publicKeyText)
        put("created_at", createdAt)
        putOrNull("certificate", certificate)
        put("confirm_each_signature", confirmEachSignature)
        put("signature_period_seconds", signaturePeriodSeconds)
    }
