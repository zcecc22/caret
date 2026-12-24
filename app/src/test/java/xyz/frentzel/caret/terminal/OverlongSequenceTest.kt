package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput
import kotlin.random.Random

/** Strings longer than the engine collects: it gives up on them midway and reads the rest as text. */
@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class OverlongSequenceTest {
    private val esc = "\u001b"
    private val long = "a".repeat(TerminalEmulator.TERMINAL_CONTROL_ARGS__DEFAULT_MAX_LENGTH + 4_000)

    private fun filtered(input: String): ByteArray {
        val filter = ImageSequenceFilter()
        val src = input.toByteArray()
        val dst = ByteArray(filter.maxOutput(src.size))
        return dst.copyOf(filter.filter(src, src.size, dst))
    }

    private fun screenAfter(input: String): String {
        val emulator = TerminalEmulator(NoopTerminalOutput(), 40, 10, 10, 20, 100, NoopTerminalClient())
        val bytes = filtered(input)
        emulator.append(bytes, bytes.size)
        return emulator.screen.transcriptText.trim()
    }

    @Test
    fun `a Clipboard copy too long for the engine doesn't spill onto the screen`() =
        assertEquals("before after", screenAfter("before $esc]52;c;$long\u0007after"))

    @Test
    fun `an over-long DCS doesn't spill onto the screen`() =
        assertEquals("before after", screenAfter("before ${esc}P+q$long$esc\\after"))

    @Test
    fun `an over-long APC doesn't spill onto the screen`() =
        assertEquals("before after", screenAfter("before ${esc}_G$long$esc\\after"))

    @Test
    fun `an image can't hide behind an over-long string`() {
        for (start in listOf("$esc]2;", "${esc}P+q", "${esc}_G")) {
            val out = String(filtered("$start$long$esc]1337;File=inline=1:QUJD\u0007"))
            assertFalse(start.drop(1), "]1337;" in out)
        }
    }

    @Test
    fun `an over-long string without an end doesn't swallow the lines after it`() =
        assertEquals("prompt", screenAfter("$esc]2;$long\r\nprompt"))

    @Test
    fun `a Clipboard copy past the engine's larger limit doesn't spill either`() =
        assertEquals("before after", screenAfter("before $esc]52;c;${"a".repeat(110_000)}\u0007after"))

    /** Random mixes of what strings are made of: whatever the server sends, the engine never starts an image. */
    @Test
    fun `no input makes the engine read an image`() {
        val pieces = listOf(
            esc, esc, "]", "P", "_", "\\", "1337;", "01337;", "2;", "52;c;", "q", "0;1", "#", "File=inline=1:", "QUJD", "[",
            "\u0007", "\u0018", "\u001a", "\u0000", "\r", "\n", "\b", "\u00e9", "k", "$esc]1337;", "${esc}Pq", "$esc\\", long,
        )
        val oscType = TerminalEmulator::class.java.getDeclaredField("mOscType").apply { isAccessible = true }
        val sixel = TerminalEmulator::class.java.getDeclaredField("ESC_DCS__SIXEL").apply { isAccessible = true }
        val random = Random(1)
        repeat(1_000) {
            val input = List(random.nextInt(2, 14)) { pieces[if (random.nextInt(60) == 0) pieces.lastIndex else random.nextInt(pieces.lastIndex)] }
            val emulator = TerminalEmulator(NoopTerminalOutput(), 40, 10, 10, 20, 100, NoopTerminalClient())
            for (byte in filtered(input.joinToString(""))) {
                emulator.append(byteArrayOf(byte), 1)
                assertFalse("$input".take(300), oscType.getInt(emulator) == 1337 || sixel.getBoolean(emulator))
            }
        }
    }
}
