package xyz.frentzel.caret.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.termux.terminal.TerminalColors
import xyz.frentzel.caret.ui.design.Selenized
import java.util.Properties

/**
 * The terminal's one colour scheme, Selenized Dark, mapped onto the vendored engine's colour model.
 *
 * The engine's colour array has 259 entries: 0-15 the ANSI colours, 16-231 the colour cube, 232-255
 * the greyscale ramp, 256-258 foreground/background/cursor. Only 0-15 and 256-258 are set here;
 * the cube and the ramp keep the engine's xterm defaults.
 */
object TerminalScheme {
    val background: Int = Selenized.bg0.toArgb()
    val foreground: Int = Selenized.fg0.toArgb()
    val cursor: Int = Selenized.fg1.toArgb()
    val ansi: List<Int> = Selenized.ansi.map { it.toArgb() }

    /** Drawn by TerminalCanvas over the text, so it is translucent: bg_2 alone would vanish on bg_0. */
    val selectionHighlight: Int = Selenized.blue.copy(alpha = 0.4f).toArgb()

    /** Search hits, translucent like the selection: every match in yellow, the current one in the accent. */
    val searchMatch: Int = Selenized.yellow.copy(alpha = 0.35f).toArgb()
    val searchCurrent: Int = Selenized.cyan.copy(alpha = 0.55f).toArgb()

    fun toColorProperties(): Properties =
        Properties().apply {
            setProperty("foreground", hex(foreground))
            setProperty("background", hex(background))
            setProperty("cursor", hex(cursor))
            ansi.forEachIndexed { index, colour -> setProperty("color$index", hex(colour)) }
        }

    /** The static template every new emulator's [TerminalColors] resets from at construction. */
    fun applyAsDefault() {
        TerminalColors.COLOR_SCHEME.updateWith(toColorProperties())
    }

    private fun hex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)

    /** For Compose call sites that want the background as a [Color]. */
    val backgroundColor: Color get() = Selenized.bg0
}
