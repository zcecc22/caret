package xyz.frentzel.caret.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalGridTest {
    // 1080 px at a 20.5 px advance is 52.68 cells: 52, where a truncated 20 px would claim 54.
    private val cells = CellMetrics(width = 20.5f, height = 49, top = 10)

    @Test
    fun `whole cells only, by the real advance`() {
        assertEquals(52, cells.grid(1080, 1999).columns)
    }

    @Test
    fun `the space above row 0 counts, so the last row is never cut off`() {
        assertEquals(40, cells.grid(1080, 40 * 49 + 10).rows)
        assertEquals(39, cells.grid(1080, 40 * 49 + 9).rows)
    }

    @Test
    fun `never fewer than one cell`() {
        assertEquals(TerminalGrid(1, 1), cells.grid(0, 0))
        assertEquals(TerminalGrid(1, 1), cells.grid(10, -5))
    }

    @Test
    fun `a touch anywhere in a cell finds that cell, at any column and row`() {
        for (column in 0 until 52) for (row in 0 until 40) {
            val left = cells.left(column)
            val top = cells.top(row)
            for (dx in listOf(0.1f, 10f, 20.4f)) for (dy in listOf(0f, 24f, 48.9f)) {
                assertEquals(column to row, cells.column(left + dx) to cells.row(top + dy))
            }
        }
    }

    @Test
    fun `above row 0 is not row 0`() {
        assertEquals(-1, cells.row(5f))
        assertEquals(-1, cells.column(-1f))
    }
}
