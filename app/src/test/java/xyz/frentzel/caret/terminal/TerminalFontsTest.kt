package xyz.frentzel.caret.terminal

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

/** Prompts and status lines draw their icons from Nerd Fonts, whichever Font is picked. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalFontsTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun codePoint(value: Int) = String(Character.toChars(value))

    @Test
    fun `every Font has the icons, and keeps its own letters`() {
        val widths = TerminalFontFamily.entries.associateWith { family ->
            val paint = Paint().apply { typeface = resolveTerminalTypeface(context, family, null); textSize = 100f }
            // A folder, a branch, a separator, and one from the Material set.
            for (icon in listOf(0xF07B, 0xE725, 0xE0B0, 0xF024B)) {
                assertTrue("$family lacks ${icon.toString(16)}", paint.hasGlyph(codePoint(icon)))
            }
            paint.measureText("X")
        }
        assertEquals(50f, widths.getValue(TerminalFontFamily.INCONSOLATA), 0.5f)
        assertEquals(60f, widths.getValue(TerminalFontFamily.JETBRAINS_MONO), 0.5f)
    }

    /** Two of the files start at their lightest weight, which looks washed out beside the others. */
    @Test
    fun `every Font is drawn at its regular weight`() {
        val ink = TerminalFontFamily.entries.associateWith { family ->
            val paint = Paint().apply { typeface = resolveTerminalTypeface(context, family, null); textSize = 100f }
            val bitmap = Bitmap.createBitmap(100, 130, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawText("H", 10f, 100f, paint)
            (0 until 130).sumOf { y -> (0 until 100).count { x -> android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 127 } }
        }
        assertTrue("$ink", ink.values.min() > ink.values.max() * 0.6)
    }

    /** The bounds of what [text] paints, in a grid at 100 px. */
    private fun drawn(text: String): android.graphics.Rect {
        val renderer = TerminalRenderer(100, resolveTerminalTypeface(context, TerminalFontFamily.INCONSOLATA, null))
        val emulator = TerminalEmulator(NoopTerminalOutput(), 10, 2, 0, 0, 100, NoopTerminalClient())
        val bytes = "\u001b[?25l$text".toByteArray()
        emulator.append(bytes, bytes.size)
        val bitmap = Bitmap.createBitmap(600, 260, Bitmap.Config.ARGB_8888)
        renderer.render(emulator, Canvas(bitmap))
        val bounds = android.graphics.Rect()
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) > 60) {
                if (bounds.isEmpty) bounds.set(x, y, x + 1, y + 1) else bounds.union(x, y, x + 1, y + 1)
            }
        }
        return bounds
    }

    @Test
    fun `media triangles no font has are drawn as plain ones, without touching the buffer`() {
        assertEquals(drawn("\u25B8"), drawn("\u23F5"))
        val line = "a\u23F4\u23F5\u23F6\u23F7".toCharArray()
        assertEquals("a\u25C2\u25B8\u25B4\u25BE", String(withTriangles(line, line.size)))
        assertEquals("a\u23F4\u23F5\u23F6\u23F7", String(line))
    }

    @Test
    fun `an icon fits its cell in proportion, and a separator fills it`() {
        val folder = drawn(codePoint(0xF07B))
        assertTrue("$folder", folder.right <= 52 && folder.width() > 30)
        assertTrue("squashed: $folder", folder.width() > folder.height())
        val separator = drawn(codePoint(0xE0B0))
        assertTrue("$separator", separator.right <= 52 && separator.height() > 90)
    }
}
