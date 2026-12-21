package xyz.frentzel.caret.ui.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

private const val WORDMARK_SPOKEN = "Caret"

/**
 * `caret>_` in the chrome's mono face: the name, then the launcher icon's two shapes, a cyan
 * chevron and a yellow cursor. TalkBack gets "Caret", not the drawn string, which would announce
 * as "caret greater-than underscore".
 */
@Composable
fun Wordmark(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(
        text =
            buildAnnotatedString {
                withStyle(SpanStyle(color = colors.onSurface)) { append(WORDMARK_SPOKEN.lowercase()) }
                withStyle(SpanStyle(color = colors.primary)) { append(">") }
                withStyle(SpanStyle(color = colors.tertiary)) { append("_") }
            },
        modifier = modifier.clearAndSetSemantics { contentDescription = WORDMARK_SPOKEN },
        style = MaterialTheme.typography.titleLarge.merge(fontFamily = ChromeMonoFontFamily),
    )
}
