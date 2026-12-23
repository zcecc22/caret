package xyz.frentzel.caret.terminal

import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * Space on either side of the grid, so column 0 isn't against the screen's edge or its rounded
 * corners. The live terminal pads by it and the settings' estimate subtracts it.
 */
val TerminalSideInset = 4.dp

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
