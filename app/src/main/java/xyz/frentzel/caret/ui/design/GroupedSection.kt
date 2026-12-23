package xyz.frentzel.caret.ui.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Where a row's text starts, and so where the hairline between rows starts. */
private val RowInset = 16.dp

/**
 * A rounded card of rows with hairlines between them, an optional capitalised [label] above and a
 * [footer] below: the grouped section of Prompt's and iOS's settings. Rows are any composables,
 * usually [GroupedRow]s; the section draws the dividers, so rows never think about being first or
 * last.
 */
@Composable
fun GroupedSection(
    modifier: Modifier = Modifier,
    label: String? = null,
    footer: String? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = RowInset, end = RowInset, bottom = 6.dp),
            )
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            // Explicit: bg_1 is also surfaceVariant, so the default would be dim_0.
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            DividedColumn(content)
        }
        if (footer != null) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = RowInset, end = RowInset, top = 6.dp),
            )
        }
    }
}

/** Stacks its children and draws a hairline above every child but the first. */
@Composable
private fun DividedColumn(content: @Composable () -> Unit) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Written by measure, read by draw in the same frame: plain storage, not state.
    val boundaries = remember { ArrayList<Int>() }
    Layout(
        content = content,
        modifier = Modifier.drawWithContent {
            drawContent()
            val inset = RowInset.toPx()
            val stroke = 1.dp.toPx()
            for (y in boundaries) {
                val start = if (rtl) 0f else inset
                val end = if (rtl) size.width - inset else size.width
                drawLine(dividerColor, Offset(start, y.toFloat()), Offset(end, y.toFloat()), stroke)
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val width = constraints.maxWidth
        val height = placeables.sumOf { it.height }
        boundaries.clear()
        var y = 0
        placeables.forEachIndexed { index, placeable ->
            if (index > 0 && placeable.height > 0) boundaries += y
            y += placeable.height
        }
        layout(width, height) {
            var top = 0
            placeables.forEach {
                it.placeRelative(0, top)
                top += it.height
            }
        }
    }
}

/**
 * One row of a [GroupedSection]: an optional [leading] icon or badge, a [title] with an optional
 * [supporting] line (mono when [supportingIsMachineText]: a host, a fingerprint), and an optional
 * [trailing] control or value. Clickable when [onClick] is given.
 */
@Composable
fun GroupedRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    supportingIsMachineText: Boolean = false,
    supportingMaxLines: Int = 2,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = RowInset, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leading != null) Box(contentAlignment = Alignment.Center) { leading() }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = titleColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (supporting != null) {
                val supportingStyle = MaterialTheme.typography.bodySmall
                val supportingColor = MaterialTheme.colorScheme.onSurfaceVariant
                if (supportingIsMachineText) {
                    MachineText(
                        supporting, style = supportingStyle, color = supportingColor,
                        maxLines = supportingMaxLines, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(supporting, style = supportingStyle, color = supportingColor)
                }
            }
        }
        if (trailing != null) trailing()
    }
}
