package xyz.frentzel.caret.terminal

/**
 * The Font for every session. [customFontUri] is a persisted SAF URI, read only when [fontFamily]
 * is `CUSTOM`. The rest is fixed: a blinking bar cursor (a program can change its shape) and the
 * engine's default Scrollback, both set in `SshConnection`.
 */
data class TerminalProfile(
    val fontFamily: String,
    val customFontUri: String? = null,
    val fontSizeSp: Float,
)

/** The profile used before the user has ever changed one. */
val DEFAULT_TERMINAL_PROFILE =
    TerminalProfile(
        fontFamily = TerminalFontFamily.INCONSOLATA.name,
        customFontUri = null,
        fontSizeSp = DEFAULT_TERMINAL_TEXT_SIZE_SP.value,
    )

/** Sane app-chosen bounds for pinch-to-resize and the settings font-size control alike - the engine itself has no opinion on font size. */
val FONT_SIZE_SP_RANGE = 8f..40f

/** Half a cursor blink: how long it shows, then hides. The preview in Settings uses it too. */
const val CURSOR_BLINK_MS = 530L
