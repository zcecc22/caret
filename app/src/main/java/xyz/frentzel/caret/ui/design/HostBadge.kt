package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * A host's mark: a rounded square tinted with its [accent], its initials in the accent. A host with
 * no accent gets a neutral bg_2 square and fg_1 initials. Decorative: the host's name is always
 * next to it, so TalkBack skips it.
 */
@Composable
fun HostBadge(name: String, accent: Color?, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val colors = MaterialTheme.colorScheme
    val fill = accent?.copy(alpha = 0.18f) ?: colors.surfaceContainerHighest
    val ink = accent ?: colors.onSurface
    Box(
        modifier = modifier
            .size(size)
            .background(fill, RoundedCornerShape(size * 0.28f))
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initials(name),
            color = ink,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * 0.38f).sp,
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

/**
 * Up to two letters: the first letters of the first two words ("Home Server" → "HS") or name parts
 * ("db-01.example" → "DE", skipping parts that start with a digit), else the first two characters
 * of a one-word name.
 */
internal fun initials(name: String): String {
    val parts = name.trim().split(Regex("[\\s._-]+")).filter { it.isNotEmpty() }
    // Parts that start with a letter make better initials: "db-01.example" is DE, not D0.
    val words = parts.filter { it.first().isLetter() }.takeIf { it.isNotEmpty() } ?: parts
    val letters = when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].takeCharacters(2)
        else -> words[0].takeCharacters(1) + words[1].takeCharacters(1)
    }
    return letters.uppercase()
}

/** The first [n] code points: an emoji is two `Char`s, and half of one draws as a box. */
private fun String.takeCharacters(n: Int): String = substring(0, offsetByCodePoints(0, minOf(n, codePointCount(0, length))))
