package xyz.frentzel.caret.terminal

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.util.Log
import androidx.annotation.FontRes
import androidx.core.net.toUri
import xyz.frentzel.caret.R

private const val LOG_TAG = "TerminalFonts"

/**
 * Affects only [TerminalCanvas]'s glyph grid, never app chrome: the chrome is the app speaking, the
 * grid is the server speaking, and only the latter is themeable.
 *
 * The bundled files are Google Fonts' variable-font releases, one file spanning the whole weight
 * range, though only the regular weight is ever requested. See /NOTICE for licences.
 */
enum class TerminalFontFamily(val displayName: String, @FontRes val fontRes: Int?) {
    INCONSOLATA("Inconsolata", R.font.inconsolata),
    JETBRAINS_MONO("JetBrains Mono", R.font.jetbrains_mono),
    FIRA_CODE("Fira Code", R.font.fira_code),
    SOURCE_CODE_PRO("Source Code Pro", R.font.source_code_pro),
    ROBOTO_MONO("Roboto Mono", R.font.roboto_mono),
    CUSTOM("Custom Font…", null),
    ;

    companion object {
        fun fromStored(name: String?): TerminalFontFamily =
            entries.firstOrNull { it.name == name } ?: INCONSOLATA
    }
}

/**
 * With the Nerd Font symbols behind every Font, so prompts and status lines show their icons whichever
 * is picked, then the system's fonts. A Font that has its own icons keeps them.
 *
 * Never throws. A revoked SAF permission or a deleted custom font falls back to the bundled default
 * instead of crashing the terminal.
 */
fun resolveTerminalTypeface(
    context: Context,
    fontFamily: TerminalFontFamily,
    customFontUri: String?
): Typeface {
    if (fontFamily == TerminalFontFamily.CUSTOM) {
        val loaded = customFontUri?.let { loadCustomTypeface(context, it) }
        if (loaded != null) return loaded
        Log.w(
            LOG_TAG,
            "Custom font unavailable (uri=$customFontUri) - falling back to bundled default"
        )
    }
    val resId =
        (if (fontFamily == TerminalFontFamily.CUSTOM) TerminalFontFamily.INCONSOLATA else fontFamily).fontRes
    return runCatching {
        // Fira Code's and Source Code Pro's files start at their lightest weight.
        withSymbols(context, Font.Builder(context.resources, resId!!).setFontVariationSettings("'wght' 400").build())
    }
        .onFailure { e -> Log.w(LOG_TAG, "Failed to load $fontFamily: ${e.message}") }
        .getOrDefault(Typeface.MONOSPACE)
}

private fun withSymbols(context: Context, font: Font): Typeface {
    val symbols = Font.Builder(context.resources, R.font.symbols_nerd_font).build()
    return Typeface.CustomFallbackBuilder(FontFamily.Builder(font).build())
        .addCustomFallback(FontFamily.Builder(symbols).build())
        .setSystemFallback("monospace")
        .build()
}

private fun loadCustomTypeface(context: Context, uriString: String): Typeface? =
    runCatching {
        val uri = uriString.toUri()
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            withSymbols(context, Font.Builder(pfd).build())
        }
    }.onFailure { e -> Log.w(LOG_TAG, "Failed to load custom font $uriString: ${e.message}") }
        .getOrNull()
