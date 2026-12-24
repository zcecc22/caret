package xyz.frentzel.caret.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

internal fun copyToClipboard(context: Context, text: String) {
    if (text.isEmpty()) return
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("terminal", text))
}

/** Null when there is nothing on the Clipboard that reads as text. */
internal fun clipboardText(context: Context): String? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
}
