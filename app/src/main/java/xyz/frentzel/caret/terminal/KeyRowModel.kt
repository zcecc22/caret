package xyz.frentzel.caret.terminal

import android.content.res.Configuration
import android.view.KeyEvent
import com.termux.terminal.KeyHandler

data class KeyboardDeviceInfo(
    val isVirtual: Boolean,
    val isExternal: Boolean,
    val isEnabled: Boolean,
    val isKeyboard: Boolean,
    val isAlphabetic: Boolean,
)

/**
 * Tablet keyboard covers, some Bluetooth keyboards and OEM skins show up only as an `InputDevice`
 * and never set `Configuration.keyboard`. An external keyboard ignores `hardKeyboardHidden`: with
 * "Show on-screen keyboard while physical keyboard is active" on, the window manager reports
 * `HARDKEYBOARDHIDDEN_YES` for it. Built-in keyboards keep that veto, which covers a closed lid.
 */
fun shouldHideKeyBar(
    hideWithKeyboard: Boolean,
    keyboard: Int,
    hardKeyboardHidden: Int,
    devices: List<KeyboardDeviceInfo>,
): Boolean {
    if (!hideWithKeyboard) return false
    val usable = devices.filter { it.isKeyboard && it.isAlphabetic && it.isEnabled && !it.isVirtual }
    if (usable.any { it.isExternal }) return true
    if (hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_YES) return false
    return usable.isNotEmpty() ||
        (keyboard != Configuration.KEYBOARD_NOKEYS && hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO)
}

/** What a key in the row does when tapped. */
sealed interface RowKeyAction {
    /** An Android keycode, with extra [KeyHandler] modifiers, encoded by the terminal engine. */
    data class Special(val keyCode: Int, val extraModifiers: Int = 0, val repeats: Boolean = false) : RowKeyAction

    data object CtrlLatch : RowKeyAction

    data object AltLatch : RowKeyAction

    data object Paste : RowKeyAction
}

/**
 * The fixed key row, left to right. [label] is what the cell draws; [description] is what TalkBack
 * reads, since a bare arrow or `⇤` says nothing aloud. The row draws each key as an icon (`KeyRow`);
 * [label] is the same glyph in text, for docs and tests.
 */
enum class RowKey(val label: String, val description: String, val action: RowKeyAction) {
    ESC("⎋", "Escape", RowKeyAction.Special(KeyEvent.KEYCODE_ESCAPE)),
    TAB("⇥", "Tab", RowKeyAction.Special(KeyEvent.KEYCODE_TAB)),

    /** Back-tab: the engine encodes a shifted Tab as `ESC [ Z`. */
    SHIFT_TAB("⇤", "Shift Tab", RowKeyAction.Special(KeyEvent.KEYCODE_TAB, KeyHandler.KEYMOD_SHIFT)),
    CTRL("^", "Control modifier", RowKeyAction.CtrlLatch),
    ALT("⌥", "Alt modifier", RowKeyAction.AltLatch),
    PASTE("⎘", "Paste from clipboard", RowKeyAction.Paste),
    LEFT("←", "Left arrow", RowKeyAction.Special(KeyEvent.KEYCODE_DPAD_LEFT, repeats = true)),
    RIGHT("→", "Right arrow", RowKeyAction.Special(KeyEvent.KEYCODE_DPAD_RIGHT, repeats = true)),
    UP("↑", "Up arrow", RowKeyAction.Special(KeyEvent.KEYCODE_DPAD_UP, repeats = true)),
    DOWN("↓", "Down arrow", RowKeyAction.Special(KeyEvent.KEYCODE_DPAD_DOWN, repeats = true)),
}
