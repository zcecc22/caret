package xyz.frentzel.caret

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.HiltAndroidApp
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.ssh.sweepOrphanedHardwareKeys
import xyz.frentzel.caret.terminal.TerminalScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security
import javax.inject.Inject

/**
 * Android ships a stripped-down "BC" security provider. sshj needs the full BouncyCastle
 * implementation, so it must be swapped in before any sshj call is made: this is the single most
 * common way sshj-on-Android goes wrong.
 */
@HiltAndroidApp
class CaretApplication : Application() {

    @Inject
    lateinit var credentialDao: CredentialDao

    override fun onCreate() {
        val startedAt = System.currentTimeMillis()
        super.onCreate()
        Security.removeProvider("BC")
        Security.insertProviderAt(BouncyCastleProvider(), 1)
        // Every emulator copies its colours from the engine's static template at construction, and
        // the scheme never changes, so setting it once here covers every session.
        TerminalScheme.applyAsDefault()

        ProcessLifecycleOwner.get().lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val referenced = credentialDao.observeAll().first()
                    .mapNotNull { it.keystoreAlias }
                    .toSet()
                sweepOrphanedHardwareKeys(referenced, startedAt)
            }
        }
    }
}
