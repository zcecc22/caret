package xyz.frentzel.caret.core.prefs

import android.content.Context

private const val PREFS_NAME = "caret_prefs"

/** The one SharedPreferences file the small settings wrappers share. */
internal fun sharedPrefs(context: Context) =
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
