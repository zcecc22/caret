package xyz.frentzel.caret.ui.design

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * The chrome's type: the system sans, bold large titles, semibold titles, plain body. Machine text
 * (hosts, fingerprints, key types, the terminal) is mono through [MachineText], never through these
 * styles.
 *
 * Sizes follow Material 3 except the headline and title steps, which are heavier and a little
 * tighter: a screen opens on a large bold title, as in Prompt, and rows read by their semibold
 * names.
 */
private val Sans = FontFamily.Default

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Sans,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = weight,
    letterSpacing = tracking.em,
)

val CaretTypography = Typography(
    displayLarge = style(57, 64, FontWeight.Bold, -0.02),
    displayMedium = style(45, 52, FontWeight.Bold, -0.02),
    displaySmall = style(36, 44, FontWeight.Bold, -0.02),
    // The large title a screen opens on.
    headlineLarge = style(32, 40, FontWeight.Bold, -0.015),
    headlineMedium = style(28, 36, FontWeight.Bold, -0.01),
    headlineSmall = style(24, 32, FontWeight.SemiBold, -0.01),
    // The collapsed top bar title, dialog titles.
    titleLarge = style(20, 28, FontWeight.SemiBold, -0.005),
    // Tile and row names.
    titleMedium = style(16, 22, FontWeight.SemiBold),
    titleSmall = style(14, 20, FontWeight.SemiBold),
    bodyLarge = style(16, 24, FontWeight.Normal),
    bodyMedium = style(14, 20, FontWeight.Normal),
    bodySmall = style(12, 16, FontWeight.Normal, 0.01),
    labelLarge = style(14, 20, FontWeight.Medium),
    labelMedium = style(12, 16, FontWeight.Medium, 0.02),
    // Section labels above grouped sections, in capitals.
    labelSmall = style(11, 16, FontWeight.SemiBold, 0.06),
)
