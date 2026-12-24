package xyz.frentzel.caret.terminal

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HardwareKeyCodeTest {
    private val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    private val alt = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON

    private fun code(keyCode: Int, meta: Int) =
        hardwareKeyCode(ComposeKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, keyCode, 0, meta)), cursorApp = false, keypadApp = false)

    @Test
    fun `Ctrl with Alt sends the control character after an ESC`() {
        assertEquals("\u0006", code(KeyEvent.KEYCODE_F, ctrl))
        assertEquals("\u001b\u0006", code(KeyEvent.KEYCODE_F, ctrl or alt))
    }
}
