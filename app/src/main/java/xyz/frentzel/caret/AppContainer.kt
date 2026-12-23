package xyz.frentzel.caret

import xyz.frentzel.caret.core.net.AndroidNetworkMonitor
import android.content.Context
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.GroupDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.service.AppForeground
import xyz.frentzel.caret.service.SessionAlerts
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyEnrolment
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.RemoteExec
import xyz.frentzel.caret.ssh.SessionManager
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.ssh.fido.SecurityKeyGate
import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.sshj.SshjBackend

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
    val groupDao: GroupDao get() = database.groupDao
    val credentialDao: CredentialDao get() = database.credentialDao

    val vaultCrypto by lazy { VaultCrypto() }
    val biometricGate by lazy { BiometricGate() }
    // elapsedRealtime keeps counting through deep sleep: an approval period is wall time, not awake time.
    val signatureGate by lazy { SignatureGate { android.os.SystemClock.elapsedRealtime() } }
    val securityKeyGate by lazy { SecurityKeyGate() }
    val hostVerificationGate by lazy { HostVerificationGate() }
    val keyboardInteractiveGate by lazy { KeyboardInteractiveGate() }
    val appForeground = AppForeground()
    val sessionAlerts by lazy { SessionAlerts(appContext) { appForeground.inForeground.value } }

    val credentialVault by lazy {
        CredentialVault(vaultCrypto, credentialDao, biometricGate, keyboardInteractiveGate, signatureGate, securityKeyGate)
    }
    val remoteExec by lazy { RemoteExec(appContext, sshBackend, hostVerificationGate, keyboardInteractiveGate) }
    val keyEnrolment by lazy { KeyEnrolment(remoteExec) }
    val sessionManager by lazy {
        SessionManager(
            appContext, hostDao, hostVerificationGate, keyboardInteractiveGate, sessionAlerts, sshBackend,
            AndroidNetworkMonitor(appContext),
        )
    }
}

val Context.appContainer: AppContainer
    get() = (applicationContext as CaretApplication).container
