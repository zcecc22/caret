package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

class TerminalRowCoordinatesTest {

    private fun emulator(transcriptRows: Int = 100): TerminalEmulator =
        TerminalEmulator(NoopTerminalOutput(), 20, 4, 0, 0, transcriptRows, NoopTerminalClient())

    @Test
    fun `collectTerminalRows spans from the top of scrollback to the bottom of the live screen`() {
        val emulator = emulator()
        emulator.append("first\r\nsecond\r\nthird\r\nfourth\r\n".toByteArray(), 30)

        val rows = collectTerminalRows(emulator)

        assertEquals(emulator.screen.activeTranscriptRows + emulator.mRows, rows.size)
        assertEquals("first", rows.first().trimEnd())
    }

    @Test
    fun `externalRowAt converts a collectTerminalRows index back to topRow's coordinate system`() {
        val emulator = emulator()
        emulator.append("first\r\nsecond\r\nthird\r\nfourth\r\n".toByteArray(), 30)

        val transcriptRows = emulator.screen.activeTranscriptRows
        assertEquals(-transcriptRows, externalRowAt(emulator, 0))
        assertEquals(0, externalRowAt(emulator, transcriptRows))
    }
}
