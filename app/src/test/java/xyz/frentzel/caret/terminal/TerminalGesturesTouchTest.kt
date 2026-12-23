package xyz.frentzel.caret.terminal

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** [terminalGestures] on its own: what a drag, a flick and a touch hand the screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class TerminalGesturesTouchTest {
    @get:Rule
    val compose = createComposeRule()

    private var dragged = 0f
    private var wheeled = 0f
    private var starts = 0
    private var mouse = false

    private fun show() = compose.setContent {
        Box(
            Modifier.fillMaxSize().testTag("t").terminalGestures(
                onDrag = { dragged += it },
                onScrollStart = { starts++ },
                onPinch = {}, onTap = {}, onLongPress = {},
                isMouseReportingActive = { mouse },
                onMouseWheel = { _, dy -> wheeled += dy },
            ),
        )
    }

    private fun swipe(distance: Float, steps: Int, stepMillis: Long, holdAtEnd: Boolean) =
        compose.onNodeWithTag("t").performTouchInput {
            down(Offset(centerX, height * 0.2f))
            repeat(steps) { moveBy(Offset(0f, distance / steps), delayMillis = stepMillis) }
            if (holdAtEnd) {
                advanceEventTime(300)
                moveBy(Offset(0f, 0.01f))
            }
            up()
        }

    @Test
    fun `a held drag scrolls exactly the finger's travel past the slop`() {
        show()
        swipe(300f, steps = 20, stepMillis = 40, holdAtEnd = true)
        compose.waitForIdle()
        assertTrue("dragged $dragged", dragged in 250f..301f)
    }

    @Test
    fun `a flick carries on past the finger's travel`() {
        show()
        swipe(300f, steps = 6, stepMillis = 8, holdAtEnd = false)
        compose.waitForIdle()
        assertTrue("a flick of 300 px went $dragged", dragged > 600f)
    }

    @Test
    fun `a flick with mouse tracking carries on as wheel travel`() {
        mouse = true
        show()
        swipe(300f, steps = 6, stepMillis = 8, holdAtEnd = false)
        compose.waitForIdle()
        assertTrue("wheel travel $wheeled", wheeled > 600f)
    }

    @Test
    fun `a finger landing stops a fling, and every touch starts the scroll afresh`() {
        show()
        compose.mainClock.autoAdvance = false
        swipe(300f, steps = 6, stepMillis = 8, holdAtEnd = false)
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("t").performTouchInput { down(center) }
        val atTouch = dragged
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals("the fling went on under the finger", atTouch, dragged, 0.5f)
        compose.onNodeWithTag("t").performTouchInput { up() }
        assertEquals(2, starts)
    }
}
