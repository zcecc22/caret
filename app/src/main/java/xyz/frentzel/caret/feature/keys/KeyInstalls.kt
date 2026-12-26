package xyz.frentzel.caret.feature.keys

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.isBiometricCancellation
import xyz.frentzel.caret.core.crypto.unlockFailureMessage
import xyz.frentzel.caret.core.db.dao.CredentialDao
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.CredentialEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.core.net.download
import xyz.frentzel.caret.core.net.httpsUrl
import xyz.frentzel.caret.feature.host.deleteCredentialIfOrphaned
import xyz.frentzel.caret.ssh.AuthorizedKeys
import xyz.frentzel.caret.ssh.KeyInstallResult
import xyz.frentzel.caret.ssh.KeyInstaller
import xyz.frentzel.caret.ssh.resolveConnectionSpec

/** How far one server is. */
internal sealed interface InstallProgress {
    data object Waiting : InstallProgress
    data object Running : InstallProgress
    data class Done(val result: KeyInstallResult) : InstallProgress
}

/**
 * The one installation of Public Keys at a time. It outlives its screen, because a server must not
 * be left between its old Keys and the check of the new ones.
 */
internal class KeyInstalls : ViewModel() {
    /** Where a Credential's fingerprint prompt appears; null while there is no screen. Never kept alive from here. */
    var activity: ComponentActivity?
        get() = screen.get()
        set(value) {
            screen = WeakReference(value)
        }
    private var screen = WeakReference<ComponentActivity>(null)

    /** What the address held when it was last asked, and which address. */
    var fetched by mutableStateOf<Pair<String, AuthorizedKeys>?>(null)
        private set
    var fetching by mutableStateOf(false)
        private set

    /** What went wrong, and with which address. */
    var fetchError by mutableStateOf<Pair<String, String>?>(null)
        private set

    val progress = mutableStateMapOf<Long, InstallProgress>()
    var running by mutableStateOf(false)
        private set

    fun fetch(address: String, get: (java.net.URL) -> String = ::download) {
        if (fetching) return
        fetched = null
        val url = httpsUrl(address)
        fetchError = if (url == null) address to "Enter an address that starts with https://" else null
        if (url == null) return
        fetching = true
        viewModelScope.launch {
            try {
                fetched = address to withContext(Dispatchers.IO) { AuthorizedKeys.parse(get(url)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                fetchError = address to e.message.orEmpty()
            } catch (e: Exception) {
                fetchError = address to "Couldn't get the Public Keys. ${e.message ?: "The connection failed."}"
            } finally {
                fetching = false
            }
        }
    }

    /** One server after the other, so their questions come one at a time; one that fails doesn't stop the rest. */
    fun start(targets: List<HostEntity>, install: suspend (HostEntity, ComponentActivity?) -> KeyInstallResult) {
        if (running || targets.isEmpty()) return
        running = true
        progress.clear()
        targets.forEach { progress[it.id] = InstallProgress.Waiting }
        viewModelScope.launch {
            try {
                for (host in targets) {
                    progress[host.id] = InstallProgress.Running
                    progress[host.id] = InstallProgress.Done(install(host, activity))
                }
            } finally {
                running = false
            }
        }
    }

    /** Forgets what is done, unless it is still at work: its results then wait for the next visit. */
    fun close() {
        if (running) return
        progress.clear()
        fetched = null
        fetchError = null
    }
}

/**
 * Installs [keys] on [host]. With [signInWith], the check signs in with that Key, and the server uses
 * it from then on; its old Password goes, as when it is replaced in the editor.
 */
internal suspend fun installOn(
    host: HostEntity,
    keys: AuthorizedKeys,
    signInWith: CredentialEntity?,
    activity: ComponentActivity?,
    hostDao: HostDao,
    credentialDao: CredentialDao,
    credentialVault: CredentialVault,
    installer: KeyInstaller,
): KeyInstallResult {
    val switchTo = signInWith?.takeIf { it.id != host.credentialId }
    val (spec, newLogin) = try {
        resolveConnectionSpec(host, hostDao, credentialVault, activity) to switchTo?.let { credentialVault.resolve(it.id, activity) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return KeyInstallResult.Failed("Not changed. " + if (e.isBiometricCancellation()) "You cancelled the unlock." else unlockFailureMessage(e))
    }
    return withContext(NonCancellable) {
        val result = withContext(Dispatchers.IO) { installer.install(spec, keys, newLogin) }
        if (result is KeyInstallResult.Installed && switchTo != null) {
            try {
                // Read again: it may have been edited or deleted meanwhile.
                hostDao.getById(host.id)?.takeIf { it.credentialId == host.credentialId }?.let {
                    hostDao.update(it.copy(credentialId = switchTo.id))
                    deleteCredentialIfOrphaned(host.credentialId, host.id, hostDao, credentialDao)
                }
            } catch (_: Exception) {
                return@withContext KeyInstallResult.Failed("The new Keys are in ${result.path}, but Caret couldn't switch this server to the Key. Pick it in the server editor.")
            }
        }
        result
    }
}
