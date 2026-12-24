package xyz.frentzel.caret.terminal

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.feature.session.SessionItem
import xyz.frentzel.caret.feature.session.SessionKey
import xyz.frentzel.caret.ssh.SessionStatus
import xyz.frentzel.caret.testing.PHONE
import xyz.frentzel.caret.ui.design.CaretTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = PHONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class KeyRowTest {
    @get:Rule
    val compose = createComposeRule()

    private val pressed = mutableListOf<String>()

    private fun row(keysEnabled: Boolean = true) = compose.setContent {
        CaretTheme {
            KeyRow(
                keysEnabled = keysEnabled,
                ctrlLatched = false, altLatched = false,
                onCtrlToggle = { pressed += "ctrl" }, onAltToggle = { pressed += "alt" },
                onSpecialKey = { code, mods -> pressed += "$code/$mods" },
                sessionKey = { SessionKey(SessionItem(1, "Production", SessionStatus.CONNECTED), count = 2, onClick = {}) },
            )
        }
    }

    @Test
    fun withTheSessionNotConnected_theKeysSendNothing() {
        row(keysEnabled = false)
        compose.onNodeWithContentDescription(RowKey.TAB.description).performClick()
        compose.onNodeWithContentDescription(RowKey.LEFT.description).performClick()
        assertTrue("sent $pressed", pressed.isEmpty())
    }

    @Test
    fun aTouchAndroidTakesAwayPressesNoArrow() {
        row()
        compose.onNodeWithContentDescription(RowKey.LEFT.description).performTouchInput { down(center); advanceEventTime(50); cancel() }
        compose.waitForIdle()
        assertTrue("sent $pressed", pressed.isEmpty())
        compose.onNodeWithContentDescription(RowKey.LEFT.description).performClick()
        assertEquals(1, pressed.size)
    }

    /** Ten columns, each centred over a letter of the keyboard's top row. */
    private fun assertTenColumns(window: Dp, rowHeight: Float) {
        row()
        val names = listOf("Production, live, 2 Sessions") + RowKey.entries.map { it.description }
        assertEquals(10, names.size)
        names.forEachIndexed { column, name ->
            val bounds = compose.onNodeWithContentDescription(name).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertEquals("$name is off its letter", (window * (column + 0.5f) / 10).value, ((bounds.left + bounds.right) / 2).value, 1f)
            assertEquals("$name's width", window.value / 10, (bounds.right - bounds.left).value, 1f)
            assertEquals("$name's height", rowHeight, (bounds.bottom - bounds.top).value, 1f)
        }
    }

    @Test
    fun theKeysSitAboveTheLetters() = assertTenColumns(412.dp, rowHeight = 61.4f)

    @Test
    @Config(qualifiers = "w360dp-h740dp-xxhdpi")
    fun theKeysSitAboveTheLettersOnANarrowPhone() = assertTenColumns(360.dp, rowHeight = 53.7f)

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xxhdpi")
    fun theKeysSitAboveTheLettersSideways() = assertTenColumns(915.dp, rowHeight = 47.3f)

    /** Worked out by hand from HeliBoard v4.2's `config.xml` and `KeyboardParams`. */
    @Test
    fun theSizesAreHeliBoards() {
        val upright = KeyRowMetrics.of(412.dp, 915.dp)
        assertEquals(52.4f, upright.keyHeight.value, 0.2f)
        assertEquals(4.5f, upright.horizontalGap.value, 0.1f)
        assertEquals(9.0f, upright.verticalGap.value, 0.1f)
        val sideways = KeyRowMetrics.of(915.dp, 412.dp)
        assertEquals(38.3f, sideways.keyHeight.value, 0.2f)
        assertEquals(8.4f, sideways.horizontalGap.value, 0.1f)
    }

    @Test
    fun holdingAnArrowRepeats_andDraggingAwayRepeatsFaster() {
        row()
        val left = "${android.view.KeyEvent.KEYCODE_DPAD_LEFT}/0"
        compose.mainClock.autoAdvance = false
        val arrow = compose.onNodeWithContentDescription(RowKey.LEFT.description)
        fun heldFor(ms: Long, drag: Float): Int {
            pressed.clear()
            arrow.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(600) // past the repeat timeout
            if (drag > 0f) arrow.performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, -drag)) }
            pressed.clear()
            compose.mainClock.advanceTimeBy(ms)
            val count = pressed.count { it == left }
            pressed.clear()
            arrow.performTouchInput { up() }
            compose.mainClock.advanceTimeBy(100)
            // A hold that repeated sends nothing more on release.
            assertTrue("release sent $pressed", pressed.isEmpty())
            return count
        }
        val still = heldFor(1_000, drag = 0f)
        val dragged = heldFor(1_000, drag = 2_000f)
        assertTrue("held still repeated $still times", still >= 5)
        assertTrue("dragged away repeated $dragged times, still $still", dragged >= still * 3)
    }

    @Test
    fun aShortTapOnAnArrowSendsOnce() {
        row()
        compose.onNodeWithContentDescription(RowKey.LEFT.description).performClick()
        compose.waitForIdle()
        assertEquals(listOf("${android.view.KeyEvent.KEYCODE_DPAD_LEFT}/0"), pressed)
    }

    @Test
    fun keysSendWhatTheyDidBefore() {
        row()
        RowKey.entries.forEach { compose.onNodeWithContentDescription(it.description).performClick() }
        val expected = RowKey.entries.map {
            when (val a = it.action) {
                is RowKeyAction.Special -> "${a.keyCode}/${a.extraModifiers}"
                RowKeyAction.CtrlLatch -> "ctrl"
                RowKeyAction.AltLatch -> "alt"
            }
        }
        assertEquals(expected, pressed)
    }

    @Test
    fun latchingKeysSayWhichWayTheyWent() {
        val felt = mutableListOf<HapticFeedbackType>()
        val recorder = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }
        compose.setContent {
            CaretTheme {
                var ctrl by remember { mutableStateOf(false) }
                CompositionLocalProvider(LocalHapticFeedback provides recorder) {
                    KeyRow(
                        ctrlLatched = ctrl, altLatched = false,
                        onCtrlToggle = { ctrl = !ctrl }, onAltToggle = {},
                        onSpecialKey = { _, _ -> },
                    )
                }
            }
        }
        val ctrlKey = compose.onNodeWithContentDescription(RowKey.CTRL.description)
        ctrlKey.performClick()
        ctrlKey.performClick()
        compose.onNodeWithContentDescription(RowKey.TAB.description).performClick()
        assertEquals(
            listOf(HapticFeedbackType.ToggleOn, HapticFeedbackType.ToggleOff, HapticFeedbackType.KeyboardTap),
            felt,
        )
    }
}
