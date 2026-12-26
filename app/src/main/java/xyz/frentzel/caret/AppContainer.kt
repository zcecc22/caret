package xyz.frentzel.caret

import android.content.Context
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.hasBiometric
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.net.AndroidNetworkMonitor
import xyz.frentzel.caret.service.AppForeground
import xyz.frentzel.caret.service.SessionAlerts
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KNOWN_HOSTS_FILE_NAME
import xyz.frentzel.caret.ssh.KeyInstaller
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.TofuKnownHostsVerifier
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.sshj.SshjBackend
import xyz.frentzel.caret.ssh.SignatureHistory
import java.io.File

/**
 * The app's object graph, wired by hand: one instance of each, created on first use. Owned by
 * [CaretApplication]; activities and services read it through [Context.appContainer].
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val database by lazy { CaretDatabase(appContext) }

    /** The SSH library. Switching libraries is a new backend and this line. */
    val sshBackend: SshBackend = SshjBackend

    val hostDao: HostDao get() = database.hostDao
    val credentialDao: CredentialDao get() = database.credentialDao

    val vaultCrypto by lazy { VaultCrypto() }
    val biometricGate by lazy { BiometricGate() }
    val signatureGate by lazy { SignatureGate() }
    val securityKeyGate by lazy { SecurityKeyGate() }
    val hostVerificationGate by lazy { HostVerificationGate() }
    val keyboardInteractiveGate by lazy { KeyboardInteractiveGate() }
    // Not the plain files folder: Android copies that to a new phone.
    val signatureHistory by lazy { SignatureHistory(File(appContext.noBackupFilesDir, "signature_history")) }
    val appForeground = AppForeground()
    val sessionAlerts by lazy { SessionAlerts(appContext) { appForeground.inForeground.value } }

    val credentialVault by lazy {
        CredentialVault(vaultCrypto, credentialDao, biometricGate, keyboardInteractiveGate, signatureGate, securityKeyGate, appContext::hasBiometric)
    }
    internal val keyInstaller by lazy {
        KeyInstaller(sshBackend, keyboardInteractiveGate, hostVerificationGate, signatureHistory) { label ->
            // No Session of its own, so an id no Session has.
            TofuKnownHostsVerifier(File(appContext.filesDir, KNOWN_HOSTS_FILE_NAME), hostVerificationGate, sessionId = -1, label)
        }
    }
    val sessionManager by lazy {
        SessionManager(
            appContext, hostVerificationGate, keyboardInteractiveGate, sessionAlerts, sshBackend,
            AndroidNetworkMonitor(appContext), signatureHistory,
        )
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as CaretApplication).container
