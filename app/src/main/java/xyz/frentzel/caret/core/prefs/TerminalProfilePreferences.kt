package xyz.frentzel.caret.core.prefs

import android.content.Context
import androidx.core.content.edit
import xyz.frentzel.caret.terminal.DEFAULT_TERMINAL_PROFILE
import xyz.frentzel.caret.terminal.TerminalProfile

private const val KEY_FONT_FAMILY = "terminal_font_family"
private const val KEY_CUSTOM_FONT_URI = "terminal_custom_font_uri"
private const val KEY_FONT_SIZE_SP = "terminal_font_size_sp"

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
        )
    }

    fun set(context: Context, profile: TerminalProfile) {
        sharedPrefs(context).edit {
            putString(KEY_FONT_FAMILY, profile.fontFamily)
            putString(KEY_CUSTOM_FONT_URI, profile.customFontUri)
            putFloat(KEY_FONT_SIZE_SP, profile.fontSizeSp)
        }
    }
}
