package xyz.frentzel.caret.testing

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ui.design.Selenized

/**
 * Sample servers, groups and keys for the review screenshots. The keys are public halves only,
 * made for these pictures; nothing here is a secret or belongs to a real machine.
 */
internal object SampleData {
    const val ED25519 = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jI"
    const val ECDSA =
        "ecdsa-sha2-nistp256 AAAAE2VjZHNhLXNoYTItbmlzdHAyNTYAAAAIbmlzdHAyNTYAAABBBIqClmMw4wuBic6i/B00jHq/5Bis3SwcjSMBNgjLmc471uvF+qHuzM3YtyokU11S7da6P74Yu9KxcyZBPceeRRo="
    const val SK_ED25519 =
        "sk-ssh-ed25519@openssh.com AAAAGnNrLXNzaC1lZDI1NTE5QG9wZW5zc2guY29tAAAAIKsbKkq83pb/TWyRqlRMn82CnWYydBhuy0ocTXobV7jIAAAABHNzaDo="

    /** The SHA256 fingerprint shown for [ED25519]. */
    const val ED25519_FINGERPRINT = "SHA256:SV7Ow5QYImEB/IIN1hItBJCWyjJguAdP1jqdzjBHfSo"

    /** The SHA256 fingerprint shown for [ECDSA]. */
    const val ECDSA_FINGERPRINT = "SHA256:dzc1rsxWilzIrrxrgHGzWUmqNry/leZZMpXYmxd4PmU"

    val work = GroupEntity(id = 1, name = "Work", color = Selenized.blue.toArgb())
    val homeLab = GroupEntity(id = 2, name = "Home lab", color = Selenized.orange.toArgb())
    val groups = listOf(work, homeLab)

    val hosts = listOf(
        host(1, "Production", "prod.example.com", "deploy", work),
        host(2, "Staging", "staging.example.com", "deploy", work, port = 2222),
        host(3, "CI runner", "ci-01.example.com", "build", work, color = Selenized.violet),
        host(4, "NAS", "nas.local", "admin", homeLab),
        host(5, "Raspberry Pi", "pi.local", "pi", homeLab, color = Selenized.magenta),
        host(6, null, "router.lan", "root", homeLab),
        host(7, "VPS", "203.0.113.7", "root"),
    )

    fun host(
        id: Long,
        label: String?,
        hostname: String,
        user: String,
        group: GroupEntity? = null,
        port: Int = 22,
        color: Color? = null,
    ) = HostEntity(
        id = id, label = label, hostname = hostname, port = port, username = user, credentialId = 1,
        lastConnectedAt = null, createdAt = 0, groupId = group?.id, color = color?.toArgb(),
    )

    fun key(id: Long, label: String, publicKey: String) = CredentialEntity(
        // Placeholder bytes, never decrypted: a key row without a sealed secret reads as damaged,
        // and the editor would then offer to re-import it.
        id = id, type = CredentialType.PRIVATE_KEY.name, label = label, keystoreAlias = null, secretIv = ByteArray(12),
        secretCiphertext = ByteArray(32), passphraseIv = null, passphraseCiphertext = null, publicKeyText = publicKey,
        createdAt = 0,
    )
}
