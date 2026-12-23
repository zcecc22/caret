package xyz.frentzel.caret.ui.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color

/**
 * Selenized Dark (https://github.com/jan-warchol/selenized), the app's only palette. Every colour
 * in the UI and the terminal comes from here: no `Color(0x...)` literal belongs anywhere else.
 */
object Selenized {
    val bg0 = Color(0xFF103C48)
    val bg1 = Color(0xFF184956)
    val bg2 = Color(0xFF2D5B69)
    val dim0 = Color(0xFF72898F)
    val fg0 = Color(0xFFADBCBC)
    val fg1 = Color(0xFFCAD8D9)

    val red = Color(0xFFFA5750)
    val green = Color(0xFF75B938)
    val yellow = Color(0xFFDBB32D)
    val blue = Color(0xFF4695F7)
    val magenta = Color(0xFFF275BE)
    val cyan = Color(0xFF41C7B9)
    val orange = Color(0xFFED8649)
    val violet = Color(0xFFAF88EB)

    val brRed = Color(0xFFFF665C)
    val brGreen = Color(0xFF84C747)
    val brYellow = Color(0xFFEBC13D)
    val brBlue = Color(0xFF58A3FF)
    val brMagenta = Color(0xFFFF84CD)
    val brCyan = Color(0xFF53D6C7)
    val brOrange = Color(0xFFFD9456)
    val brViolet = Color(0xFFBD96FA)

    /** ANSI 0-15: bg_1, the accents, dim_0; then bg_2, the bright accents, fg_1. */
    val ansi: List<Color> = listOf(
        bg1, red, green, yellow, blue, magenta, cyan, dim0,
        bg2, brRed, brGreen, brYellow, brBlue, brMagenta, brCyan, fg1,
    )

    /** Accent choices offered for host and group tags. */
    val tagAccents: List<Color> = listOf(red, orange, yellow, green, cyan, blue, violet, magenta)
}

/** Material 3 roles mapped onto Selenized Dark. */
// One UI accent: bright violet, for buttons, links, switches, selection and latched keys. Plain
// violet is 4.3:1 on bg_0, under WCAG's 4.5:1 for text; bright violet is 5.1:1 (AccentContrastTest).
// Cyan and magenta stay in the terminal (ANSI) and the logo.
val SelenizedColorScheme: ColorScheme = darkColorScheme(
    primary = Selenized.brViolet,
    onPrimary = Selenized.bg0,
    primaryContainer = Selenized.bg2,
    onPrimaryContainer = Selenized.brViolet,
    inversePrimary = Selenized.bg0,
    secondary = Selenized.blue,
    onSecondary = Selenized.bg0,
    secondaryContainer = Selenized.bg2,
    onSecondaryContainer = Selenized.fg1,
    tertiary = Selenized.brViolet,
    onTertiary = Selenized.bg0,
    tertiaryContainer = Selenized.bg2,
    onTertiaryContainer = Selenized.brViolet,
    error = Selenized.red,
    onError = Selenized.bg0,
    errorContainer = Selenized.bg2,
    onErrorContainer = Selenized.brRed,
    background = Selenized.bg0,
    onBackground = Selenized.fg0,
    surface = Selenized.bg0,
    onSurface = Selenized.fg0,
    surfaceVariant = Selenized.bg1,
    onSurfaceVariant = Selenized.dim0,
    surfaceTint = Selenized.bg0,
    inverseSurface = Selenized.fg0,
    inverseOnSurface = Selenized.bg0,
    outline = Selenized.dim0,
    outlineVariant = Selenized.bg2,
    scrim = Selenized.bg0,
    surfaceBright = Selenized.bg2,
    surfaceDim = Selenized.bg0,
    surfaceContainerLowest = Selenized.bg0,
    surfaceContainerLow = Selenized.bg1,
    surfaceContainer = Selenized.bg1,
    // Dialogs sit on bg_1: on bg_2 even body text (fg_0) is under 4:1. bg_2 is for caps and wells.
    surfaceContainerHigh = Selenized.bg1,
    surfaceContainerHighest = Selenized.bg2,
)
