package xyz.frentzel.caret.core.prefs

import android.content.Context
import androidx.core.content.edit

private const val KEY_URL = "public_keys_url"

/** The address Public Keys were last installed from, so it is typed once. */
object KeysUrlPreferences {
    fun get(context: Context): String = sharedPrefs(context).getString(KEY_URL, null).orEmpty()

    fun set(context: Context, url: String) = sharedPrefs(context).edit { putString(KEY_URL, url) }
}
