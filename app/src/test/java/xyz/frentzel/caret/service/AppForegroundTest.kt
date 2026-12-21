package xyz.frentzel.caret.service

import org.junit.Assert.assertEquals
import org.junit.Test

class AppForegroundTest {
    private val foreground = AppForeground()

    @Test
    fun startsInTheBackground() {
        assertEquals(false, foreground.inForeground.value)
    }

    @Test
    fun foregroundWhileAnyActivityIsStarted() {
        foreground.activityStarted()
        foreground.activityStarted()
        foreground.activityStopped()
        assertEquals(true, foreground.inForeground.value)

        foreground.activityStopped()
        assertEquals(false, foreground.inForeground.value)
    }

    @Test
    fun aStrayStopDoesNotPushTheCountBelowZero() {
        foreground.activityStopped()
        foreground.activityStarted()
        assertEquals(true, foreground.inForeground.value)
    }
}
