package xyz.frentzel.caret.ssh

import android.app.Application
import android.os.Looper
import android.os.VibratorManager
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SessionBellTest {
    @Test
    fun `a bell vibrates, and a second one within a second does not`() {
        val context = RuntimeEnvironment.getApplication()
        val vibrator = shadowOf(context.getSystemService(VibratorManager::class.java).defaultVibrator)
        val bell = SessionBell(context)
        bell.ring()
        assertEquals(150L, vibrator.milliseconds)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals(false, vibrator.isVibrating)
        bell.ring()
        assertEquals("rang again after 0.2 s", false, vibrator.isVibrating)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        bell.ring()
        assertEquals(true, vibrator.isVibrating)
    }
}
