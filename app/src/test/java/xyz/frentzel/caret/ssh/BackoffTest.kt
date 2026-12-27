package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Test

class BackoffTest {
    private val start = 1_000_000L

    private fun waits(at: (Int) -> Long) = generateSequence(Backoff(2_000, start)) { it.next() }.take(7).mapIndexed { i, b -> b.waitMs(at(i)) }.toList()

    @Test
    fun `waits double up to 30 seconds`() =
        assertEquals(listOf(2_000L, 4_000, 8_000, 16_000, 30_000, 30_000, 30_000), waits { start })

    @Test
    fun `after 10 minutes without a lasting connection a try comes every 5`() {
        val tenMinutes = 10 * 60_000L
        assertEquals(30_000L, Backoff(2_000, start, tries = 9).waitMs(start + tenMinutes - 1))
        assertEquals(5 * 60_000L, Backoff(2_000, start, tries = 9).waitMs(start + tenMinutes))
    }

    @Test
    fun `days of tries don't overflow`() = assertEquals(30_000L, Backoff(2_000, start, tries = 1_000_000).waitMs(start))
}
