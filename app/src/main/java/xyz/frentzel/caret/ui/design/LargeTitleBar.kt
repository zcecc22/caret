package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.frentzel.caret.R

/**
 * A screen's large bold title that collapses into a small bar as the content scrolls, with an
 * optional back button. Pass [scrollBehavior] from `TopAppBarDefaults.exitUntilCollapsedScrollBehavior()`
 * and put its `nestedScrollConnection` on the scrolling content. The bar sits on the background
 * until content scrolls under it, then on bg_1.
 *
 * The window insets are zero: `MainActivity`'s Scaffold has already applied the system bars.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LargeTitleBar(
    title: String,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    LargeTopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier,
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_sym_arrow_back), contentDescription = "Back")
                }
            }
        },
        actions = actions,
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = colors.background,
            scrolledContainerColor = colors.surfaceContainer,
            // fg_1, the emphasis colour: the title is the one thing on the screen to read first.
            titleContentColor = Selenized.fg1,
            navigationIconContentColor = colors.onSurface,
            actionIconContentColor = colors.onSurfaceVariant,
        ),
        // Material's 152dp default leaves a band of empty space above every title.
        expandedHeight = ExpandedHeight,
        scrollBehavior = scrollBehavior,
    )
}

private val ExpandedHeight = 112.dp
