package xyz.frentzel.caret.terminal

import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.max

/**
 * Space on either side of the grid, so column 0 isn't against the screen's edge or its rounded
 * corners. The live terminal pads by it and the settings' estimate subtracts it.
 */
val TerminalSideInset = 4.dp

/** A terminal's size in character cells. */
data class TerminalGrid(val columns: Int, val rows: Int)

/**
 * Where [TerminalRenderer] draws the grid, in pixels from the top left of the canvas: the one place
 * that turns pixels into cells and back, so what a finger hits is what is drawn there.
 *
 * [width] is the font's real advance, which need not be whole. [top] is where row 0 starts: the
 * renderer leaves a line spacing less the ascent above it. Rows here are screen rows, 0 at the top.
 */
data class CellMetrics(val width: Float, val height: Int, val top: Int) {
    init {
        require(width > 0f && height > 0) { "a cell needs a size: $width x $height" }
    }

    /** Whole pixels, for the engine, which reports the cell size to programs that ask (CSI 14t, 16t). */
    val widthPx: Int get() = width.toInt().coerceAtLeast(1)

    fun column(x: Float): Int = floor(x / width).toInt()

    fun row(y: Float): Int = floor((y - top) / height).toInt()

    fun left(column: Int): Float = column * width

    fun top(row: Int): Float = (top + row * height).toFloat()

    /**
     * How many whole cells fit. The one formula for the live terminal and the settings' estimate, so
     * the estimate is the grid a session gets. [top] counts, or the last row is cut off at its foot.
     */
    fun grid(widthPx: Int, heightPx: Int): TerminalGrid =
        TerminalGrid(
            columns = max(1, (widthPx / width).toInt()),
            rows = max(1, (heightPx - top.coerceAtLeast(0)) / height),
        )
}
