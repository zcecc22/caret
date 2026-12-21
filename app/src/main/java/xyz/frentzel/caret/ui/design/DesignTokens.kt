package xyz.frentzel.caret.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R

/**
 * The chrome's mono face, independent of the user's chosen terminal font. Same bundled
 * `R.font.jetbrains_mono` asset as the terminal, but as a Compose `FontFamily`: the chrome is the
 * app speaking, the grid is the server speaking, and only the latter is themeable.
 */
val ChromeMonoFontFamily = FontFamily(Font(R.font.jetbrains_mono))

/** Fixed here so no call site scales it. */
val StatusSquareSize: Dp = 8.dp

/** Status means condition, never identity: green, yellow, red, and dim_0 for "nothing to report". */
object StatusColors {
    @Composable
    @ReadOnlyComposable
    fun ok(): Color = Selenized.green

    @Composable
    @ReadOnlyComposable
    fun warn(): Color = Selenized.yellow

    @Composable
    @ReadOnlyComposable
    fun crit(): Color = Selenized.red

    @Composable
    @ReadOnlyComposable
    fun neutral(): Color = Selenized.dim0
}
