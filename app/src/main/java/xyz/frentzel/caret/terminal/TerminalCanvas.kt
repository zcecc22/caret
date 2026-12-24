package xyz.frentzel.caret.terminal

import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TextStyle
import kotlin.math.max
import kotlin.math.min

val DEFAULT_TERMINAL_TEXT_SIZE_SP = 14.sp

/**
 * Redraws without recomposing: [frame] is read during the draw phase, so bumping it elsewhere
 * scopes Compose's invalidation to this draw. The session screen coalesces those to ~16 ms.
 *
 * [topRow] is the external buffer row at the viewport's top (`<= 0`; 0 is the live screen bottom).
 * [onMeasured] fires with the new grid and cell size whenever the pixel size or font metrics
 * change, undebounced.
 */
@Composable
fun TerminalCanvas(
    emulator: TerminalEmulator?,
    frame: IntState,
    onMeasured: (TerminalGrid, CellMetrics) -> Unit,
    selectionColor: Int,
    modifier: Modifier = Modifier,
    fontSizeSp: TextUnit = DEFAULT_TERMINAL_TEXT_SIZE_SP,
    typeface: Typeface = Typeface.MONOSPACE,
    lineHeightMultiplier: Float = 1f,
    topRow: Int = 0,
    selection: TerminalSelection? = null,
    /** Asked for on every draw, so highlights move with the text under them. */
    searchHighlights: () -> List<SearchHighlight> = { emptyList() },
) {
    val density = LocalDensity.current
    val renderer =
        remember(density, fontSizeSp, typeface, lineHeightMultiplier) {
            val textSizePx = with(density) { fontSizeSp.toPx() }.toInt()
            TerminalRenderer(textSizePx, typeface, lineHeightMultiplier)
        }

    // A font resize changes the cell grid without the layout box resizing, so cols/rows have to be
    // recomputed on a renderer change too, beyond onSizeChanged.
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(renderer, boxSize) {
        if (boxSize.width == 0 || boxSize.height == 0) return@LaunchedEffect
        onMeasured(renderer.cells.grid(boxSize.width, boxSize.height), renderer.cells)
    }

    Canvas(
        modifier =
            modifier
                .fillMaxSize()
                // drawTerminal calls the raw Canvas's drawColor(), which paints the current clip
                // rect and not this composable's measured bounds; unclipped, the fill bleeds into
                // whatever is above it.
                .clipToBounds()
                .onSizeChanged { size -> boxSize = size },
    ) {
        drawTerminal(emulator, renderer, frame, topRow, selection, selectionColor, searchHighlights)
    }
}

private fun DrawScope.drawTerminal(
    emulator: TerminalEmulator?,
    renderer: TerminalRenderer,
    frame: IntState,
    topRow: Int,
    selection: TerminalSelection?,
    selectionColor: Int,
    searchHighlights: () -> List<SearchHighlight>,
) {
    @Suppress("UNUSED_EXPRESSION")
    frame.intValue

    val nativeCanvas = drawContext.canvas.nativeCanvas
    // TerminalRenderer paints a cell's background only when it differs from
    // palette[COLOR_INDEX_BACKGROUND], so ordinary cells rely entirely on this clear. Reading the
    // live palette instead of clearing to black gets a non-black scheme onto blank cells and the
    // area past the last row.
    val backgroundColor = emulator?.mColors?.mCurrentColors?.get(TextStyle.COLOR_INDEX_BACKGROUND)
        ?: TerminalScheme.background
    nativeCanvas.drawColor(backgroundColor)
    if (emulator != null) {
        renderer.render(emulator, nativeCanvas, topRow)
        drawSearchHighlights(emulator, renderer.cells, topRow, searchHighlights())
        if (selection != null) drawSelectionHighlight(
            emulator,
            renderer.cells,
            topRow,
            selection.normalized(),
            selectionColor
        )
    }
}

/**
 * One search hit to paint, from ([startRow], [startCol]) up to but not including ([endRow],
 * [endCol]): it covers several rows when the text wrapped. Rows are in `topRow`'s coordinates.
 */
data class SearchHighlight(val startRow: Int, val startCol: Int, val endRow: Int, val endCol: Int, val color: Int)

private fun DrawScope.drawSearchHighlights(
    emulator: TerminalEmulator,
    cells: CellMetrics,
    topRow: Int,
    highlights: List<SearchHighlight>,
) {
    for (h in highlights) drawCells(emulator, cells, topRow, h.startRow, h.startCol, h.endRow, h.endCol, Color(h.color))
}

/**
 * Drawn over whatever TerminalRenderer.render already painted, rather than threading a selection
 * rectangle through the port's row loop. [highlightColor] comes from the caller because the
 * engine's colour model has no selection slot at all.
 */
private fun DrawScope.drawSelectionHighlight(
    emulator: TerminalEmulator,
    cells: CellMetrics,
    topRow: Int,
    selection: TerminalSelection,
    highlightColor: Int,
) = drawCells(
    emulator, cells, topRow,
    selection.startRow, selection.startCol, selection.endRow, selection.endCol + 1,
    Color(highlightColor),
)

/** Fills a run of text that may cross rows: to the right edge, whole rows, then up to [endCol]. */
private fun DrawScope.drawCells(
    emulator: TerminalEmulator,
    cells: CellMetrics,
    topRow: Int,
    startRow: Int,
    startCol: Int,
    endRow: Int,
    endCol: Int,
    color: Color,
) {
    for (screenRow in max(0, startRow - topRow)..min(emulator.mRows - 1, endRow - topRow)) {
        val row = screenRow + topRow
        val from = if (row == startRow) startCol.coerceIn(0, emulator.mColumns) else 0
        val to = if (row == endRow) endCol.coerceIn(from, emulator.mColumns) else emulator.mColumns
        drawRect(
            color = color,
            topLeft = Offset(cells.left(from), cells.top(screenRow)),
            size = Size((to - from) * cells.width, cells.height.toFloat()),
        )
    }
}
