package xyz.frentzel.caret.feature.host

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.ssh.GeneratedKeyAlgorithm
import xyz.frentzel.caret.ssh.generateKeyPair
import xyz.frentzel.caret.testing.SampleData

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HostEditorsTest {
    private fun editors(activity: ComponentActivity) = ViewModelProvider(activity)[HostEditors::class.java]

    /** Its Public Key may already be on the server: a rotation used to lose the Private Key for good. */
    @Test
    fun `a rotation keeps the generated Key and the typed Password`() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val key = generateKeyPair(GeneratedKeyAlgorithm.ED25519)
            editors(controller.get()).open(null).apply {
                hostname = "prod.example.com"
                password = "hunter2"
                generatedKey = key
            }
            controller.recreate()
            val form = editors(controller.get()).open(null)
            assertEquals("prod.example.com", form.hostname)
            assertEquals("hunter2", form.password)
            assertEquals(key, form.generatedKey)
        }
    }

    @Test
    fun `a closed form is forgotten, and each server has its own`() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val editors = editors(controller.get())
            editors.open(null).generatedKey = generateKeyPair(GeneratedKeyAlgorithm.ED25519)
            assertEquals("prod.example.com", editors.open(SampleData.hosts.first()).hostname)
            assertNull(editors.open(null).generatedKey)
            editors.open(null).password = "hunter2"
            editors.close()
            assertEquals("", editors.open(null).password)
        }
    }
}
