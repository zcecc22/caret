package xyz.frentzel.caret.feature.host

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.dao.HostDao
import xyz.frentzel.caret.core.db.entities.HostEntity
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.testing.testBackend

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HostEditorSaveTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val db = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)

    @After
    fun close() = db.close()

    /** A write that has reached the database but not yet reported back, as when the phone turns at that moment. */
    private class SlowHostDao(private val dao: HostDao, private val report: CompletableDeferred<Unit>) : HostDao by dao {
        val inserts = AtomicInteger()

        override suspend fun insert(host: HostEntity): Long {
            val id = dao.insert(host)
            inserts.incrementAndGet()
            withContext(Dispatchers.IO) { report.await() }
            return id
        }
    }

    @Test
    fun `a rotation during the save closes the form instead of offering to save again`() {
        val report = CompletableDeferred<Unit>()
        val hosts = SlowHostDao(db.hostDao, report)
        val vault = CredentialVault(VaultCrypto(), db.credentialDao, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        ViewModelProvider(compose.activity)[HostEditors::class.java].open(null).apply {
            hostname = "prod.example.com"
            username = "deploy"
            pickAuthKind(AuthKind.KEYBOARD_INTERACTIVE, null)
        }
        var shown by mutableStateOf(true)
        var closed = 0
        compose.setContent {
            if (shown) {
                AddEditHostScreen(
                    existing = null, hostDao = hosts, credentialVault = vault, keyFormats = testBackend.keyFormats,
                    credentialDao = db.credentialDao, onDone = { closed++ },
                )
            }
        }
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { hosts.inserts.get() == 1 }
        // The old screen goes and a new one takes over the same form, as on a rotation.
        shown = false
        compose.waitForIdle()
        shown = true
        compose.waitForIdle()
        report.complete(Unit)
        compose.waitUntil(5_000) { closed > 0 }
        assertEquals(1, hosts.inserts.get())
    }

    /** It is a line of its own in a Signature's prompt, and one line everywhere else. */
    @Test
    fun `a label with a line break is saved as one line`() {
        val vault = CredentialVault(VaultCrypto(), db.credentialDao, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        val form = HostEditorState(HostDraft(null, null.formFields())).apply {
            label = " prod\nweb  server\n"
            hostname = "prod.example.com"
            username = "deploy"
            pickAuthKind(AuthKind.KEYBOARD_INTERACTIVE, null)
        }
        val saved = runBlocking {
            form.save(null, db.hostDao, db.credentialDao, vault, compose.activity)
            db.hostDao.observeAll().first().single()
        }
        assertEquals("prod web server", saved.label)
    }
}
