package xyz.frentzel.caret.core.prefs

import androidx.core.content.edit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.frentzel.caret.terminal.TerminalFontFamily
import xyz.frentzel.caret.testing.FakeContext

class TerminalProfilePreferencesTest {
    @get:Rule
    val dir = TemporaryFolder()

    /** Before v0.11.0 there were more settings: what they stored is ignored, and so is an unknown Font. */
    @Test
    fun `settings from before they were removed are ignored`() {
        val context = FakeContext(dir.root)
        sharedPrefs(context).edit {
            putString("terminal_font_family", "A_REMOVED_FONT")
            putFloat("terminal_font_size_sp", 18f)
            putFloat("terminal_line_height", 1.5f)
            putString("terminal_cursor_style", "UNDERLINE")
            putBoolean("terminal_cursor_blink", false)
            putInt("terminal_scrollback_lines", 50_000)
            putString("bell_mode", "SILENT")
        }
        val profile = TerminalProfilePreferences.get(context)
        assertEquals(TerminalFontFamily.INCONSOLATA, TerminalFontFamily.fromStored(profile.fontFamily))
        assertEquals(18f, profile.fontSizeSp)
    }
}
