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
 * [onMeasured] fires with the new (cols, rows, cellWidthPx, cellHeightPx) whenever the pixel size
 * or font metrics change, undebounced.
 */
@Composable
fun TerminalCanvas(
    emulator: TerminalEmulator?,
    frame: IntState,
    onMeasured: (cols: Int, rows: Int, cellWidthPx: Int, cellHeightPx: Int) -> Unit,
    modifier: Modifier = Modifier,
    fontSizeSp: TextUnit = DEFAULT_TERMINAL_TEXT_SIZE_SP,
    typeface: Typeface = Typeface.MONOSPACE,
    lineHeightMultiplier: Float = 1f,
    topRow: Int = 0,
    selection: TerminalSelection? = null,
    selectionColor: Int = 0x662196F3,
    searchHighlights: List<SearchHighlight> = emptyList(),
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
        val cellWidthPx = renderer.fontWidth.toInt().coerceAtLeast(1)
        val cellHeightPx = renderer.fontLineSpacing.coerceAtLeast(1)
        // Columns from the real advance the canvas draws with: dividing by the truncated width
        // would claim more columns than fit whenever the advance is fractional, cutting off the last.
        val cols = max(1, (boxSize.width / renderer.fontWidth.coerceAtLeast(1f)).toInt())
        val rows = max(1, boxSize.height / cellHeightPx)
        onMeasured(cols, rows, cellWidthPx, cellHeightPx)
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
    searchHighlights: List<SearchHighlight>,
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
        drawSearchHighlights(emulator, renderer, topRow, searchHighlights)
        if (selection != null) drawSelectionHighlight(
            emulator,
            renderer,
            topRow,
            selection.normalized(),
            selectionColor
        )
    }
}

/**
 * Where TerminalRenderer draws a screen row's cells: its first row starts one line spacing plus the
 * (negative) ascent down, not at 0, so `row * lineSpacing` put highlights a fraction of a row high.
 */
private fun rowTop(renderer: TerminalRenderer, screenRow: Int): Float =
    (renderer.fontLineSpacingAndAscent + screenRow * renderer.fontLineSpacing).toFloat()

/** One search hit to paint: [externalRow] in the same coordinates as `topRow`. */
data class SearchHighlight(val externalRow: Int, val col: Int, val length: Int, val color: Int)

private fun DrawScope.drawSearchHighlights(
    emulator: TerminalEmulator,
    renderer: TerminalRenderer,
    topRow: Int,
    highlights: List<SearchHighlight>,
) {
    if (highlights.isEmpty()) return
    val cellWidth = renderer.fontWidth
    val cellHeight = renderer.fontLineSpacing.toFloat()
    for (h in highlights) {
        val screenRow = h.externalRow - topRow
        if (screenRow !in 0 until emulator.mRows) continue
        val start = h.col.coerceIn(0, emulator.mColumns)
        val end = (h.col + h.length).coerceIn(start, emulator.mColumns)
        drawRect(
            color = Color(h.color),
            topLeft = Offset(start * cellWidth, rowTop(renderer, screenRow)),
            size = Size((end - start) * cellWidth, cellHeight),
        )
    }
}

/**
 * Drawn over whatever TerminalRenderer.render already painted, rather than threading a selection
 * rectangle through the vendored port's row loop. [highlightColor] comes from the caller because
 * the engine's colour model has no selection slot at all.
 */
private fun DrawScope.drawSelectionHighlight(
    emulator: TerminalEmulator,
    renderer: TerminalRenderer,
    topRow: Int,
    selection: TerminalSelection,
    highlightColor: Int
) {
    val cellWidth = renderer.fontWidth
    val cellHeight = renderer.fontLineSpacing.toFloat()
    val highlight = Color(highlightColor)
    val firstScreenRow = max(0, selection.startRow - topRow)
    val lastScreenRow = min(emulator.mRows - 1, selection.endRow - topRow)
    if (firstScreenRow > lastScreenRow) return
    for (screenRow in firstScreenRow..lastScreenRow) {
        val externalRow = screenRow + topRow
        val startCol = if (externalRow == selection.startRow) selection.startCol else 0
        val endColExclusive =
            if (externalRow == selection.endRow) selection.endCol + 1 else emulator.mColumns
        drawRect(
            color = highlight,
            topLeft = Offset(startCol * cellWidth, rowTop(renderer, screenRow)),
            size = Size((endColExclusive - startCol) * cellWidth, cellHeight),
        )
    }
}
