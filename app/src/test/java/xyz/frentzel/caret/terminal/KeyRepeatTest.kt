package xyz.frentzel.caret.terminal

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyRepeatTest {
    @Test
    fun `on the key the repeat runs at the system rate`() {
        assertEquals(50L, repeatIntervalMs(dragPx = 0f, stepPx = 60f, baseMs = 50L))
    }

    @Test
    fun `dragging away speeds it up with the distance`() {
        assertEquals(25L, repeatIntervalMs(dragPx = 60f, stepPx = 60f, baseMs = 50L))
        assertEquals(16L, repeatIntervalMs(dragPx = 120f, stepPx = 60f, baseMs = 50L))
    }

    @Test
    fun `the speed-up stops at three times, and never goes under 16 ms`() {
        assertEquals(16L, repeatIntervalMs(dragPx = 10_000f, stepPx = 60f, baseMs = 50L))
        assertEquals(33L, repeatIntervalMs(dragPx = 10_000f, stepPx = 60f, baseMs = 100L))
        assertEquals(16L, repeatIntervalMs(dragPx = 10_000f, stepPx = 60f, baseMs = 20L))
    }

    @Test
    fun `distance counts only outside the key, in any direction`() {
        assertEquals(0f, distanceOutside(Offset(10f, 10f), 40f, 40f), 0f)
        assertEquals(30f, distanceOutside(Offset(20f, -30f), 40f, 40f), 0f)
        assertEquals(5f, distanceOutside(Offset(43f, 44f), 40f, 40f), 0.001f)
    }
}
