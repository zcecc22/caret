package xyz.frentzel.caret.terminal

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.frentzel.caret.ui.design.Selenized

/** The ANSI mapping CLAUDE.md documents: 0-7 bg_1 + accents + dim_0, 8-15 bg_2 + brights + fg_1. */
class TerminalSchemeTest {

    @Test
    fun `sixteen ANSI colours`() {
        assertEquals(16, TerminalScheme.ansi.size)
    }

    @Test
    fun `normal and bright ends of the ramp`() {
        assertEquals(Selenized.bg1.toArgb(), TerminalScheme.ansi[0])
        assertEquals(Selenized.red.toArgb(), TerminalScheme.ansi[1])
        assertEquals(Selenized.cyan.toArgb(), TerminalScheme.ansi[6])
        assertEquals(Selenized.dim0.toArgb(), TerminalScheme.ansi[7])
        assertEquals(Selenized.bg2.toArgb(), TerminalScheme.ansi[8])
        assertEquals(Selenized.brRed.toArgb(), TerminalScheme.ansi[9])
        assertEquals(Selenized.brCyan.toArgb(), TerminalScheme.ansi[14])
        assertEquals(Selenized.fg1.toArgb(), TerminalScheme.ansi[15])
    }

    @Test
    fun `foreground, background and cursor`() {
        assertEquals(Selenized.fg0.toArgb(), TerminalScheme.foreground)
        assertEquals(Selenized.bg0.toArgb(), TerminalScheme.background)
        assertEquals(Selenized.fg1.toArgb(), TerminalScheme.cursor)
    }

    @Test
    fun `engine properties are well-formed hex`() {
        val props = TerminalScheme.toColorProperties()
        assertEquals("#103C48", props.getProperty("background"))
        assertEquals("#ADBCBC", props.getProperty("foreground"))
        assertEquals("#184956", props.getProperty("color0"))
        assertEquals("#CAD8D9", props.getProperty("color15"))
    }
}
