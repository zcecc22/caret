package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Test

class BellThrottleTest {
    @Test
    fun `a burst of bells rings once a second`() {
        val throttle = BellThrottle(1_000)
        // 50 bells in half a second (cat of a binary file), then one 1.2 s after the first.
        val rung = (0 until 50).count { throttle.allow(10_000L + it * 10) } + listOf(11_200L).count { throttle.allow(it) }
        assertEquals(2, rung)
    }

    @Test
    fun `the first bell always rings, even at time zero`() {
        assertEquals(true, BellThrottle(1_000).allow(0))
    }
}
