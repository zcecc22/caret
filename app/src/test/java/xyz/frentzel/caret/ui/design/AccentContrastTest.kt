package xyz.frentzel.caret.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG 2 contrast for the accent and the text it carries. 4.5:1 is the bar for normal text. */
class AccentContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun assertAtLeast(min: Double, fg: Color, bg: Color, what: String) {
        val r = ratio(fg, bg)
        assertTrue("$what is %.2f:1, needs %.1f:1".format(r, min), r >= min)
    }

    private val scheme = SelenizedColorScheme

    @Test
    fun `accent text reads on the background`() =
        assertAtLeast(4.5, scheme.primary, scheme.background, "accent on bg_0")

    @Test
    fun `text on a filled button reads`() =
        assertAtLeast(4.5, scheme.onPrimary, scheme.primary, "bg_0 on the accent")

    @Test
    fun `accent on cards and dialogs is at least the large-text and control bar`() {
        // bg_1 is 4.2:1: fine for buttons' medium-weight labels and controls (3:1), short of 4.5:1.
        assertAtLeast(3.0, scheme.primary, scheme.surfaceContainer, "accent on bg_1")
        assertAtLeast(3.0, scheme.primary, scheme.surfaceContainerHigh, "accent on dialogs")
    }

    @Test
    fun `body text reads in dialogs`() =
        assertAtLeast(4.5, scheme.onSurface, scheme.surfaceContainerHigh, "fg_0 on dialogs")
}
