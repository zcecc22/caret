package xyz.frentzel.caret.terminal

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performTouchInput
import com.termux.terminal.TerminalEmulator
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.testing.NoopTerminalClient
import xyz.frentzel.caret.testing.NoopTerminalOutput

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SelectionHandleTest {
    @get:Rule
    val compose = createComposeRule()

    private fun drag(dx: Float) {
        compose.onAllNodes(isRoot())[2].performTouchInput {
            down(center)
            moveBy(Offset(dx, 0f))
            up()
        }
        compose.waitForIdle()
    }

    /** The handle kept the cell size it was first shown with, so after a zoom it moved by the wrong amount. */
    @Test
    fun `after a zoom a handle moves by the new cells`() {
        val emulator = TerminalEmulator(NoopTerminalOutput(), 40, 6, 0, 0, 100, NoopTerminalClient()).apply {
            val text = "one two three four five".toByteArray()
            append(text, text.size)
        }
        val state = TerminalSelectionState()
        var cells by mutableStateOf(CellMetrics(width = 10f, height = 20, top = 0))
        state.selectWord(emulator, cells, topRow = 0, Offset(5f, 10f))
        compose.setContent { TerminalSelectionOverlay(state, emulator, cells, topRow = 0, onCopy = {}, onPaste = {}, onShare = {}) }
        compose.waitForIdle()
        // Touched before the zoom too: the handle's touch code starts with the first touch.
        drag(20f)
        assertEquals("20 px is 2 of the first cells", 2 + 2, state.selection?.endCol)
        cells = CellMetrics(width = 20f, height = 40, top = 0)
        compose.waitForIdle()
        drag(100f)
        assertEquals("100 px is 5 of the new cells", 4 + 5, state.selection?.endCol)
    }
}
