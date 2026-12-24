package xyz.frentzel.caret.feature.host

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.feature.settings.SettingsSwitch
import xyz.frentzel.caret.ssh.GeneratedKey
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.HardwareKeyResult
import xyz.frentzel.caret.ssh.KeyEnrolment
import xyz.frentzel.caret.ssh.deleteHardwareKey
import xyz.frentzel.caret.ssh.generateHardwareKey
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.ssh.port.CryptoPolicy
import xyz.frentzel.caret.ssh.resolveProxyHops

/**
 * Only shown for an already-saved host: enrolment needs an already-authenticated session to install
 * into, which a not-yet-saved host doesn't have.
 *
 * Two separate button presses and not one combined action. Generating a key and pushing it is
 * idempotent and safe to redo; switching the saved host over to authenticate with it is a real
 * change to how the host is reached next time. Someone who only wanted the key on the server should
 * not be forced to repoint the saved host too.
 *
 * A hardware key is saved to the Keys screen as soon as the push succeeds, not on the second press: it
 * already exists in Keystore and on the server, so holding it unsaved would only leak the alias.
 */
@Composable
fun KeyEnrolmentSection(
    host: HostEntity,
    credentialVault: CredentialVault,
    hostDao: HostDao,
    keyEnrolment: KeyEnrolment,
    credentialDao: CredentialDao,
    activity: ComponentActivity,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var hardware by remember { mutableStateOf(true) }
    var pushedKey by remember { mutableStateOf<GeneratedKey?>(null) }
    var storedHardwareKeyId by remember { mutableStateOf<Long?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var switched by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Generates a Key on this device and installs it in this server's authorized_keys. You can " +
                    "then switch this server to sign in with it.",
            style = MaterialTheme.typography.bodySmall,
        )
        SettingsSwitch(
            title = "Keep in Secure Hardware",
            description = if (hardware) "Can't be exported or moved to another phone." else null,
            checked = hardware,
            onCheckedChange = { hardware = it },
            enabled = !busy,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    result = null
                    switched = false
                    pushedKey = null
                    storedHardwareKeyId = null
                    scope.launch {
                        val label = hostKeyLabel(host.label)
                        var hardwareAlias: String? = null
                        var handedToVault = false
                        try {
                            val authMethod = credentialVault.resolve(host.credentialId, activity)
                            val hops = resolveProxyHops(host, hostDao, credentialVault, activity)
                            val softwareKey: GeneratedKey?
                            val publicKeyLine: String
                            if (hardware) {
                                when (val generated = withContext(Dispatchers.Default) { generateHardwareKey(label) }) {
                                    is HardwareKeyResult.Created -> {
                                        hardwareAlias = generated.alias
                                        publicKeyLine = generated.publicKeyLine
                                        softwareKey = null
                                    }
                                    HardwareKeyResult.NotInHardware -> {
                                        result = "This phone can't keep SSH Keys in Secure Hardware. Turn off " +
                                                "\"Keep in Secure Hardware\" to push a normal Key instead."
                                        failed = true
                                        return@launch
                                    }
                                }
                            } else {
                                softwareKey = withContext(Dispatchers.Default) {
                                    generateKeyPair(GeneratedKeyAlgorithm.ED25519, label)
                                }
                                publicKeyLine = softwareKey.publicKeyLine
                            }
                            val outcome =
                                keyEnrolment.enroll(
                                    "Key Enrolment: ${host.username}@${host.hostname}",
                                    host.hostname,
                                    host.port,
                                    host.username,
                                    authMethod,
                                    publicKeyLine,
                                    hops,
                                    CryptoPolicy.of(host.allowLegacyAlgorithms),
                                )
                            result = outcome.message
                            failed = !outcome.success
                            if (outcome.success) {
                                val alias = hardwareAlias
                                if (alias != null) {
                                    handedToVault = true
                                    storedHardwareKeyId = withContext(NonCancellable) {
                                        credentialVault.storeHardwareKey(alias, publicKeyLine, label)
                                    }
                                    result = "${outcome.message} Saved in Keys."
                                } else {
                                    pushedKey = softwareKey
                                }
                            }
                        } catch (e: Exception) {
                            result = e.message ?: "Key Enrolment failed"
                            failed = true
                        } finally {
                            hardwareAlias?.let { if (!handedToVault) runCatching { deleteHardwareKey(it) } }
                            busy = false
                        }
                    }
                },
            ) { Text("Push New Key to Server") }

            if ((pushedKey != null || storedHardwareKeyId != null) && !switched) {
                Button(
                    enabled = !busy,
                    onClick = {
                        val key = pushedKey
                        val hardwareKeyId = storedHardwareKeyId
                        if (key == null && hardwareKeyId == null) return@Button
                        busy = true
                        scope.launch {
                            try {
                                val credentialId = hardwareKeyId ?: credentialVault.storePrivateKey(
                                    key!!.privateKeyPem,
                                    null,
                                    key.publicKeyLine,
                                    hostKeyLabel(host.label),
                                    requireBiometric = false,
                                    activity
                                )
                                hostDao.update(host.copy(credentialId = credentialId))
                                // The password this host signed in with is no use to anything now.
                                // Keys stay: they live in the Keys screen whoever uses them.
                                if (host.credentialId != credentialId) {
                                    deleteCredentialIfOrphaned(host.credentialId, host.id, hostDao, credentialDao)
                                }
                                switched = true
                                result = "Key installed, and this server now signs in with it."
                                failed = false
                            } catch (e: Exception) {
                                result = e.message ?: "Could not switch this server to the new Key"
                                failed = true
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { Text("Use This Key for This Server") }
            }
        }
        result?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
    }
}
