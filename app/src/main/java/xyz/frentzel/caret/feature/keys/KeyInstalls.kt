package xyz.frentzel.caret.feature.keys

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.lang.ref.WeakReference
import kotlin.concurrent.thread
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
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
import xyz.frentzel.caret.ssh.ConnectionSpec
import xyz.frentzel.caret.ssh.KeyCheckResult
import xyz.frentzel.caret.ssh.KeyEdit
import xyz.frentzel.caret.ssh.KeyInstallResult
import xyz.frentzel.caret.ssh.KeyInstaller
import xyz.frentzel.caret.ssh.resolveConnectionSpec

/** How far one server is. */
internal sealed interface InstallProgress {
    data object Waiting : InstallProgress
    data object Running : InstallProgress
    data class Checked(val result: KeyCheckResult) : InstallProgress
    data class Done(val result: KeyInstallResult) : InstallProgress
}

/** How long the connections of a check wait for the user's decision; after that, replacing signs in anew. */
private const val KEEP_LOGINS_MS = 5 * 60_000L

/**
 * The one check or installation of Public Keys at a time. An installation outlives its screen, because a server must not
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
    var checking by mutableStateOf(false)
        private set
    private var expiry: Job? = null

    // Set when the screen is gone, which ends a check: it was only for looking.
    private var left = false

    private val found get() = progress.values.mapNotNull { ((it as? InstallProgress.Checked)?.result as? KeyCheckResult.Found) }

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
    fun check(targets: List<HostEntity>, check: suspend (HostEntity, ComponentActivity?) -> KeyCheckResult) {
        if (running || targets.isEmpty()) return
        releaseLogins()
        progress.clear()
        checking = true
        run(targets) { host ->
            // The connection it brings is kept or closed, also if this ends meanwhile.
            withContext(NonCancellable) {
                InstallProgress.Checked(check(host, activity)).also { progress[host.id] = it }
            }
        }
    }

    /** Only servers that were checked: each keeps its Keys unless they are still what [install] is given. */
    fun install(targets: List<HostEntity>, install: suspend (HostEntity, KeyCheckResult.Found, ComponentActivity?) -> KeyInstallResult) {
        if (running) return
        val seen = targets.mapNotNull { host ->
            ((progress[host.id] as? InstallProgress.Checked)?.result as? KeyCheckResult.Found)?.let { host to it }
        }.toMap()
        if (seen.isEmpty()) return
        run(seen.keys.toList(), onEnd = { closeAll(seen.values) }) { host -> InstallProgress.Done(install(host, seen.getValue(host), activity)) }
    }

    private fun run(targets: List<HostEntity>, onEnd: () -> Unit = {}, work: suspend (HostEntity) -> InstallProgress) {
        running = true
        left = false
        expiry?.cancel()
        targets.forEach { progress[it.id] = InstallProgress.Waiting }
        viewModelScope.launch {
            try {
                for (host in targets) {
                    if (left && checking) break
                    progress[host.id] = InstallProgress.Running
                    progress[host.id] = work(host)
                }
            } finally {
                val gone = left && checking || !isActive
                running = false
                checking = false
                onEnd()
                if (gone) {
                    releaseLogins()
                    progress.clear()
                } else {
                    expiry = viewModelScope.launch {
                        delay(KEEP_LOGINS_MS)
                        releaseLogins()
                    }
                }
            }
        }
    }

    /** What was read stays. */
    private fun releaseLogins() {
        expiry?.cancel()
        closeAll(found)
    }

    // Closing talks to the network.
    private fun closeAll(checks: Collection<KeyCheckResult.Found>) {
        if (checks.isNotEmpty()) thread(name = "key-check-close") { checks.forEach { runCatching { it.close() } } }
    }

    override fun onCleared() = releaseLogins()

    /** Forgets what is done. An installation still at work goes on, and its results wait for the next visit. */
    fun close() {
        left = true
        fetched = null
        fetchError = null
        if (running) return
        releaseLogins()
        progress.clear()
    }
}

/** Reads the Keys of [host]; nothing changes. */
internal suspend fun checkOn(
    host: HostEntity,
    activity: ComponentActivity?,
    hostDao: HostDao,
    credentialVault: CredentialVault,
    installer: KeyInstaller,
): KeyCheckResult {
    val spec: ConnectionSpec = try {
        resolveConnectionSpec(host, hostDao, credentialVault, activity)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return KeyCheckResult.Failed("Not checked. " + unlockProblem(e))
    }
    return withContext(Dispatchers.IO) { installer.check(spec) }
}

private fun unlockProblem(e: Exception) = if (e.isBiometricCancellation()) "You cancelled the unlock." else unlockFailureMessage(e)

/**
 * Makes [edit] to the Keys [seen] on [host]. With [signInWith], the check signs in with that Key, and the server uses
 * it from then on; its old Password goes, as when it is replaced in the editor.
 */
internal suspend fun installOn(
    host: HostEntity,
    seen: KeyCheckResult.Found,
    edit: KeyEdit,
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
        withContext(NonCancellable + Dispatchers.IO) { seen.close() }
        throw e
    } catch (e: Exception) {
        withContext(NonCancellable + Dispatchers.IO) { seen.close() }
        return KeyInstallResult.Failed("Not changed. " + unlockProblem(e))
    }
    return withContext(NonCancellable) {
        val result = withContext(Dispatchers.IO) { installer.install(spec, edit.applyTo(seen.raw.orEmpty()), newLogin, seen) }
        if (result is KeyInstallResult.Installed && switchTo != null) {
            try {
                // Read again: it may have been edited or deleted meanwhile.
                hostDao.getById(host.id)?.takeIf { it.credentialId == host.credentialId }?.let {
                    hostDao.update(it.copy(credentialId = switchTo.id))
                    deleteCredentialIfOrphaned(host.credentialId, host.id, hostDao, credentialDao)
                }
            } catch (_: Exception) {
                return@withContext KeyInstallResult.Failed("The new Keys are in ${result.path}, but Caret couldn't switch this Server to the Key. Pick it in the Server editor.")
            }
        }
        result
    }
}
