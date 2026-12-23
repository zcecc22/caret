package xyz.frentzel.caret.terminal

import android.view.KeyEvent
import com.termux.terminal.KeyHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyRowModelTest {

    @Test
    fun `the row is in the documented order`() {
        assertEquals(
            listOf("ESC", "TAB", "SHIFT_TAB", "CTRL", "ALT", "PASTE", "LEFT", "RIGHT", "UP", "DOWN"),
            RowKey.entries.map { it.name },
        )
        assertEquals(
            listOf("⎋", "⇥", "⇤", "^", "⌥", "⎘", "←", "→", "↑", "↓"),
            RowKey.entries.map { it.label },
        )
    }

    @Test
    fun `shift tab is a shifted tab, which the engine encodes as back-tab`() {
        val action = RowKey.SHIFT_TAB.action as RowKeyAction.Special
        assertEquals(KeyEvent.KEYCODE_TAB, action.keyCode)
        assertEquals(KeyHandler.KEYMOD_SHIFT, action.extraModifiers)
        assertEquals("\u001b[Z", KeyHandler.getCode(action.keyCode, action.extraModifiers, false, false))
    }

    @Test
    fun `plain tab and escape send their control characters`() {
        val tab = RowKey.TAB.action as RowKeyAction.Special
        val esc = RowKey.ESC.action as RowKeyAction.Special
        assertEquals("\t", KeyHandler.getCode(tab.keyCode, tab.extraModifiers, false, false))
        assertEquals("\u001b", KeyHandler.getCode(esc.keyCode, esc.extraModifiers, false, false))
    }

    @Test
    fun `only the arrows auto-repeat`() {
        val repeating = RowKey.entries.filter { (it.action as? RowKeyAction.Special)?.repeats == true }
        assertEquals(listOf(RowKey.LEFT, RowKey.RIGHT, RowKey.UP, RowKey.DOWN), repeating)
    }

    @Test
    fun `every key has a spoken description distinct from a bare glyph`() {
        RowKey.entries.forEach { key ->
            assertTrue(key.description.length > 2)
            assertFalse(key.description == key.label)
        }
    }
}
