package xyz.frentzel.caret.terminal

import kotlin.math.max

/** A terminal's size in character cells. */
data class TerminalGrid(val columns: Int, val rows: Int)

/**
 * How many cells fit [widthPx] by [heightPx]. The one formula for the live terminal and the
 * settings' estimate, so the estimate is the grid a session gets. Columns divide by the real
 * advance [cellWidthPx], not a truncated one, which would claim a column more than fits whenever
 * the advance is fractional.
 */
fun terminalGrid(widthPx: Int, heightPx: Int, cellWidthPx: Float, cellHeightPx: Int): TerminalGrid =
    TerminalGrid(
        columns = max(1, (widthPx / cellWidthPx.coerceAtLeast(1f)).toInt()),
        rows = max(1, heightPx / cellHeightPx.coerceAtLeast(1)),
    )
