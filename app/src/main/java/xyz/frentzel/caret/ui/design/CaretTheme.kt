package xyz.frentzel.caret.ui.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** Selenized Dark, always: there is no light mode and no theme choice. */
@Composable
fun CaretTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = SelenizedColorScheme, content = content)
}
