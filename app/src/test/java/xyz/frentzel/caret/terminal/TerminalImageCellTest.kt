package xyz.frentzel.caret.terminal

import android.app.Application
import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

/**
 * An inline image (iTerm2's OSC 1337) turns cells into image tiles, whose style packs the image's
 * number and position into the colour bits. The renderer must recognise them and leave them
 * blank rather than draw them as text in arbitrary colours. Robolectric with native graphics,
 * because the engine decodes the image with BitmapFactory.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Robolectric would otherwise install Conscrypt JVM-wide, ahead of the providers the sshj tests use.
@ConscryptMode(ConscryptMode.Mode.OFF)
class TerminalImageCellTest {
    private fun emulator() =
        TerminalEmulator(NoopTerminalOutput(), 20, 4, CELL_WIDTH_PX, CELL_HEIGHT_PX, 100, NoopTerminalClient())

    private fun imageCellsIn(emulator: TerminalEmulator): Int =
        (0 until emulator.mRows).sumOf { row ->
            val line = emulator.screen.allocateFullLineIfNecessary(emulator.screen.externalToInternalRow(row))
            (0 until emulator.mColumns).count { column -> isImageCell(line.getStyle(column)) }
        }

    @Test
    fun `an inline image becomes image cells`() {
        val emulator = emulator()
        val osc = "\u001b]1337;File=inline=1;width=2;height=1:$RED_PIXEL_PNG\u0007"
        val bytes = osc.toByteArray(Charsets.US_ASCII)
        emulator.append(bytes, bytes.size)

        assertTrue("no image cells after an inline image", imageCellsIn(emulator) > 0)
    }

    @Test
    fun `text cells are not image cells`() {
        val emulator = emulator()
        val bytes = "\u001b[31;44mcoloured\u001b[0m plain".toByteArray()
        emulator.append(bytes, bytes.size)

        assertFalse(imageCellsIn(emulator) > 0)
    }

    private companion object {
        const val CELL_WIDTH_PX = 10
        const val CELL_HEIGHT_PX = 20

        // A 1x1 red PNG.
        const val RED_PIXEL_PNG =
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFBQIAX8jx0gAAAABJRU5ErkJggg=="
    }
}
