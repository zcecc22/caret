package xyz.frentzel.caret.core.prefs

import android.content.Context
import androidx.core.content.edit

private const val KEY_HIDE_KEY_BAR_WITH_KEYBOARD = "hide_key_bar_with_keyboard"

/** Whether the key row hides while a physical keyboard is attached. */
object SessionLayoutPreferences {
    fun getHideKeyBarWithKeyboard(context: Context): Boolean =
        sharedPrefs(context)
            .getBoolean(KEY_HIDE_KEY_BAR_WITH_KEYBOARD, false)

    fun setHideKeyBarWithKeyboard(context: Context, hide: Boolean) {
        sharedPrefs(context)
            .edit { putBoolean(KEY_HIDE_KEY_BAR_WITH_KEYBOARD, hide) }
    }
}
