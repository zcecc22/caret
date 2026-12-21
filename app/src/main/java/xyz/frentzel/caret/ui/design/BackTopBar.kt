package xyz.frentzel.caret.ui.design

import xyz.frentzel.caret.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable

/**
 * Placed as a screen's first child, not as a `Scaffold` `topBar` - these screens are plain scrolling
 * Columns. `MainActivity`'s Scaffold has already applied the system bar insets, hence the zeroed
 * [WindowInsets].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_sym_arrow_back), contentDescription = "Back")
            }
        },
        windowInsets = WindowInsets(0, 0, 0, 0),
    )
}
