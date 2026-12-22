package xyz.frentzel.caret.feature.host

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.After
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.core.crypto.BiometricGate
import xyz.frentzel.caret.core.crypto.CredentialVault
import xyz.frentzel.caret.core.crypto.VaultCrypto
import xyz.frentzel.caret.core.db.CaretDatabase
import xyz.frentzel.caret.core.db.dao.SqliteCredentialDao
import xyz.frentzel.caret.core.db.dao.SqliteGroupDao
import xyz.frentzel.caret.core.db.dao.SqliteHostDao
import xyz.frentzel.caret.ssh.HostVerificationGate
import xyz.frentzel.caret.ssh.KeyEnrolment
import xyz.frentzel.caret.ssh.KeyboardInteractiveGate
import xyz.frentzel.caret.ssh.RemoteExec
import xyz.frentzel.caret.ssh.SignatureGate
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.testing.assumeScreenshots
import xyz.frentzel.caret.testing.screenshot
import xyz.frentzel.caret.testing.testBackend

/** The host editor for a new host, for design review (see testing/Screenshots.kt). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HostEditorScreenshots {
    companion object {
        @JvmStatic
        @BeforeClass
        fun onlyWhenAsked() = assumeScreenshots()
    }

    @get:Rule
    val compose = createComposeRule()

    private val db = CaretDatabase(RuntimeEnvironment.getApplication(), name = null)

    @After
    fun close() = db.close()

    @Test
    fun newHost() {
        val app = RuntimeEnvironment.getApplication()
        val credentials = SqliteCredentialDao(db)
        val vault = CredentialVault(VaultCrypto(), credentials, BiometricGate(), KeyboardInteractiveGate(), SignatureGate())
        val enrolment = KeyEnrolment(RemoteExec(app, testBackend, HostVerificationGate(), KeyboardInteractiveGate()))
        compose.screenshot("host-editor") {
            AddEditHostScreen(
                existing = null, hostDao = SqliteHostDao(db), credentialVault = vault, keyFormats = testBackend.keyFormats,
                credentialDao = credentials, keyEnrolment = enrolment, groupDao = SqliteGroupDao(db), onDone = {},
            )
        }
    }
}
