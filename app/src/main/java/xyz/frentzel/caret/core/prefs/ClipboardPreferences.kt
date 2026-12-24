package xyz.frentzel.caret.core.prefs

import android.content.Context
import androidx.core.content.edit

private const val KEY_SERVERS_MAY_WRITE = "clipboard_servers_may_write"

/** Whether a program on the server may set the phone's Clipboard (OSC 52). On: tmux copies with it. */
object ClipboardPreferences {
    fun getServersMayWrite(context: Context): Boolean = sharedPrefs(context).getBoolean(KEY_SERVERS_MAY_WRITE, true)

    fun setServersMayWrite(context: Context, may: Boolean) {
        sharedPrefs(context).edit { putBoolean(KEY_SERVERS_MAY_WRITE, may) }
    }
}
