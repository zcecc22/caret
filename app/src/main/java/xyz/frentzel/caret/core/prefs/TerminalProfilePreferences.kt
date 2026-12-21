package xyz.frentzel.caret.core.prefs

import android.content.Context
import androidx.core.content.edit
import xyz.frentzel.caret.terminal.DEFAULT_TERMINAL_PROFILE
import xyz.frentzel.caret.terminal.TerminalProfile

private const val KEY_FONT_FAMILY = "terminal_font_family"
private const val KEY_CUSTOM_FONT_URI = "terminal_custom_font_uri"
private const val KEY_FONT_SIZE_SP = "terminal_font_size_sp"
private const val KEY_LINE_HEIGHT = "terminal_line_height"
private const val KEY_CURSOR_STYLE = "terminal_cursor_style"
private const val KEY_CURSOR_BLINK = "terminal_cursor_blink"
private const val KEY_SCROLLBACK_LINES = "terminal_scrollback_lines"

/**
 * The one app-wide terminal profile. SharedPreferences rather than a database row: there is only ever
 * one, SessionManager reads it synchronously at connect, and Compose observes it through
 * [rememberPrefState]. Unset keys fall back to [DEFAULT_TERMINAL_PROFILE].
 */
object TerminalProfilePreferences {
    fun get(context: Context): TerminalProfile {
        val prefs = sharedPrefs(context)
        val d = DEFAULT_TERMINAL_PROFILE
        return TerminalProfile(
            fontFamily = prefs.getString(KEY_FONT_FAMILY, null) ?: d.fontFamily,
            customFontUri = prefs.getString(KEY_CUSTOM_FONT_URI, null),
            fontSizeSp = prefs.getFloat(KEY_FONT_SIZE_SP, d.fontSizeSp),
            lineHeightMultiplier = prefs.getFloat(KEY_LINE_HEIGHT, d.lineHeightMultiplier),
            cursorStyle = prefs.getString(KEY_CURSOR_STYLE, null) ?: d.cursorStyle,
            cursorBlink = prefs.getBoolean(KEY_CURSOR_BLINK, d.cursorBlink),
            scrollbackLines = prefs.getInt(KEY_SCROLLBACK_LINES, d.scrollbackLines),
        )
    }

    fun set(context: Context, profile: TerminalProfile) {
        sharedPrefs(context).edit {
            putString(KEY_FONT_FAMILY, profile.fontFamily)
            putString(KEY_CUSTOM_FONT_URI, profile.customFontUri)
            putFloat(KEY_FONT_SIZE_SP, profile.fontSizeSp)
            putFloat(KEY_LINE_HEIGHT, profile.lineHeightMultiplier)
            putString(KEY_CURSOR_STYLE, profile.cursorStyle)
            putBoolean(KEY_CURSOR_BLINK, profile.cursorBlink)
            putInt(KEY_SCROLLBACK_LINES, profile.scrollbackLines)
        }
    }
}
