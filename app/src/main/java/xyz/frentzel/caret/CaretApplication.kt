package xyz.frentzel.caret

import android.app.Application
import android.app.NotificationManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import xyz.frentzel.caret.core.crypto.CryptoProviders
import xyz.frentzel.caret.ssh.forgetApprovalsOnScreenOff
import xyz.frentzel.caret.ssh.sweepOrphanedHardwareKeys
import xyz.frentzel.caret.terminal.TerminalScheme

class CaretApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        val startedAt = System.currentTimeMillis()
        super.onCreate()
        // Before any sshj or key code runs: platform crypto first, BouncyCastle as the fallback.
        CryptoProviders.install()
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(container.appForeground)
        forgetApprovalsOnScreenOff(this, container.signatureGate)
        // Every emulator copies its colours from the engine's static template at construction, and
        // the scheme never changes, so setting it once here covers every session.
        TerminalScheme.applyAsDefault()
        // The Bell used to notify too. A channel stays in the system's settings until it is deleted.
        getSystemService(NotificationManager::class.java).deleteNotificationChannel("bell")

        // Process-long, like the application itself.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                val referenced = container.credentialDao.observeAll().first()
                    .mapNotNull { it.keystoreAlias }
                    .toSet()
                sweepOrphanedHardwareKeys(referenced, startedAt)
            }
        }
    }
}
