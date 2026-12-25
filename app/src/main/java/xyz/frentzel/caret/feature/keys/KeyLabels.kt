package xyz.frentzel.caret.feature.keys

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialType
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.isSecurityKey
import xyz.frentzel.caret.ssh.HardwareKeyState
import xyz.frentzel.caret.ssh.hardwareKeyState

/**
 * Keystore IPC, so read off the main thread; an alias is absent until read, and maps to `null` when
 * the entry is missing or the Keystore threw.
 */
@Composable
internal fun rememberHardwareStates(keys: List<CredentialEntity>): Map<String, HardwareKeyState?> {
    val aliases = keys.filter { it.type == CredentialType.HARDWARE_KEY.name }.mapNotNull { it.keystoreAlias }
    return produceState(emptyMap(), aliases) {
        value = withContext(Dispatchers.IO) {
            aliases.associateWith { runCatching { hardwareKeyState(it) }.getOrNull() }
        }
    }.value
}

/**
 * Algorithm, plus a flag for a certificate. Where [forwarded], the flag says the certificate is not
 * sent: the agent offers only the plain key, so claiming CA reach there would mislead.
 */
internal fun keyDescription(
    key: CredentialEntity,
    forwarded: Boolean = false,
    hardware: Map<String, HardwareKeyState?> = emptyMap(),
): String =
    listOfNotNull(
        if (key.type == CredentialType.HARDWARE_KEY.name) {
            val alias = key.keystoreAlias
            when {
                alias == null -> "ECDSA · Missing"
                alias !in hardware -> "ECDSA"
                else -> "ECDSA · ${hardware[alias]?.level?.label ?: "Missing"}"
            }
        } else {
            key.publicKeyText?.substringBefore(' ')
        },
        "Security Key".takeIf { key.isSecurityKey() },
        (if (forwarded) "Certificate not forwarded" else "Certificate").takeIf { key.certificate != null },
    ).joinToString(" · ")
