package xyz.frentzel.caret.feature.settings

import androidx.compose.ui.text.font.Font
import android.content.Context
import xyz.frentzel.caret.ui.design.MachineText
import xyz.frentzel.caret.terminal.terminalGrid
import xyz.frentzel.caret.terminal.TerminalRenderer
import xyz.frentzel.caret.terminal.TerminalGrid
import xyz.frentzel.caret.terminal.KeyRowHeight
import xyz.frentzel.caret.terminal.TerminalSideInset
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.WindowInsets
import android.content.Intent
import androidx.core.net.toUri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import xyz.frentzel.caret.ui.design.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.frentzel.caret.terminal.TerminalProfile
import xyz.frentzel.caret.terminal.FONT_SIZE_SP_RANGE
import xyz.frentzel.caret.terminal.LINE_HEIGHT_MULTIPLIER_RANGE
import xyz.frentzel.caret.terminal.SCROLLBACK_LINES_RANGE
import xyz.frentzel.caret.terminal.TerminalCursorStyle
import xyz.frentzel.caret.terminal.TerminalScheme
import xyz.frentzel.caret.terminal.TerminalFontFamily
import xyz.frentzel.caret.terminal.resolveTerminalTypeface
import kotlin.math.roundToInt

/** The terminal-profile field editors behind Settings → Terminal. */
@Composable
internal fun TerminalProfileFields(
    profile: TerminalProfile,
    onChange: (TerminalProfile) -> Unit,
) {
    val context = LocalContext.current
    val pickCustomFont =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                // Persisted rather than a one-shot read permission: this URI must still be readable
                // on the next app launch.
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                onChange(
                    profile.copy(
                        fontFamily = TerminalFontFamily.CUSTOM.name,
                        customFontUri = uri.toString()
                    )
                )
            }
        }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TerminalProfilePreview(profile = profile)
        val currentFamily = TerminalFontFamily.fromStored(profile.fontFamily)
        SettingsPicker(
            title = "Font family",
            options = TerminalFontFamily.entries,
            selected = currentFamily,
            labelOf = { it.displayName },
            // Each name in its own Font, so the choice is made by seeing it.
            fontOf = { family -> family.fontRes?.let { FontFamily(Font(it)) } },
            onSelect = { family ->
                if (family == TerminalFontFamily.CUSTOM) {
                    pickCustomFont.launch(arrayOf("*/*"))
                } else {
                    onChange(profile.copy(fontFamily = family.name, customFontUri = null))
                }
            },
        )
        if (currentFamily == TerminalFontFamily.CUSTOM) {
            Text(
                profile.customFontUri?.let {
                    "Using: ${
                        displayNameForUri(
                            context,
                            it
                        ) ?: it.substringAfterLast('/')
                    }"
                } ?: "No file chosen yet",
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = { pickCustomFont.launch(arrayOf("*/*")) }) { Text("Choose Font file…") }
        }

        Text(
            "Font size: ${profile.fontSizeSp.roundToInt()} sp",
            style = MaterialTheme.typography.labelLarge
        )
        PlainSlider(
            value = profile.fontSizeSp,
            onValueChange = { onChange(profile.copy(fontSizeSp = it)) },
            valueRange = FONT_SIZE_SP_RANGE,
            steps = (FONT_SIZE_SP_RANGE.endInclusive - FONT_SIZE_SP_RANGE.start).roundToInt() - 1,
            modifier = Modifier.semantics { contentDescription = "Font size" },
        )
        TerminalGridEstimate(profile = profile)

        Text(
            "Line height: ${"%.1f".format(profile.lineHeightMultiplier)}×",
            style = MaterialTheme.typography.labelLarge
        )
        PlainSlider(
            value = profile.lineHeightMultiplier,
            onValueChange = { onChange(profile.copy(lineHeightMultiplier = it)) },
            valueRange = LINE_HEIGHT_MULTIPLIER_RANGE,
            modifier = Modifier.semantics { contentDescription = "Line height" },
        )

        Text("Cursor style", style = MaterialTheme.typography.labelLarge)
        val currentCursorStyle = TerminalCursorStyle.fromStored(profile.cursorStyle)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            TerminalCursorStyle.entries.forEachIndexed { index, style ->
                SegmentedButton(
                    selected = currentCursorStyle == style,
                    onClick = { onChange(profile.copy(cursorStyle = style.name)) },
                    shape = SegmentedButtonDefaults.itemShape(index, TerminalCursorStyle.entries.size),
                    icon = {},
                ) { Text(style.displayName) }
            }
        }

        SettingsSwitch(
            title = "Cursor blink",
            description = null,
            checked = profile.cursorBlink,
            onCheckedChange = { onChange(profile.copy(cursorBlink = it)) },
        )

        ScrollbackField(
            scrollbackLines = profile.scrollbackLines,
            onCommit = { onChange(profile.copy(scrollbackLines = it)) })
        Text(
            "Applies to new sessions, not ones already open.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * A slider without Material's tick dots or end-stop dot: the value is in the label above it. Only
 * the state-based Slider takes a custom track, so the state follows [value] from outside.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlainSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
) {
    val state = remember(valueRange, steps) { SliderState(value, steps, valueRange) }
    if (state.value != value) state.value = value
    Slider(
        state = state,
        onValueChange = onValueChange,
        modifier = modifier,
        track = {
            SliderDefaults.Track(
                sliderState = it,
                colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
                drawStopIndicator = null,
            )
        },
    )
}

/**
 * Committed on each keystroke that lands inside [SCROLLBACK_LINES_RANGE] and never clamped, so
 * typing "5" on the way to "50000" isn't snapped to 100 before the rest of the digits land. The
 * engine gives no feedback when it substitutes a rejected value, so this is the one place validation
 * happens: out-of-range input is flagged and left uncommitted instead of becoming the engine's
 * silent 2000.
 */
@Composable
internal fun ScrollbackField(scrollbackLines: Int, onCommit: (Int) -> Unit) {
    var text by remember(scrollbackLines) { mutableStateOf(scrollbackLines.toString()) }
    val inRange = text.toIntOrNull()?.let { it in SCROLLBACK_LINES_RANGE } == true
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = typed.filter(Char::isDigit)
            text.toIntOrNull()?.takeIf { it in SCROLLBACK_LINES_RANGE }?.let(onCommit)
        },
        label = { Text("Scrollback lines") },
        supportingText = { Text("%,d–%,d lines".format(SCROLLBACK_LINES_RANGE.first, SCROLLBACK_LINES_RANGE.last)) },
        isError = !inRange,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The cursor is a one-space cell, so its width matches the font's own cell at this size. */
@Composable
private fun TerminalProfilePreview(profile: TerminalProfile) {
    val context = LocalContext.current
    val fontFamily =
        remember(profile.fontFamily, profile.customFontUri) {
            FontFamily(
                resolveTerminalTypeface(
                    context,
                    TerminalFontFamily.fromStored(profile.fontFamily),
                    profile.customFontUri,
                ),
            )
        }
    val textStyle =
        TextStyle(
            color = Color(TerminalScheme.foreground),
            fontFamily = fontFamily,
            fontSize = profile.fontSizeSp.sp,
            lineHeight = (profile.fontSizeSp * profile.lineHeightMultiplier).sp,
        )
    val cursorStyle = TerminalCursorStyle.fromStored(profile.cursorStyle)
    val cursorColor = Color(TerminalScheme.cursor)
    val blinkPhase =
        if (profile.cursorBlink) {
            rememberInfiniteTransition(label = "cursor blink")
                .animateFloat(0f, 1f, infiniteRepeatable(tween(1000, easing = LinearEasing)), label = "phase")
        } else {
            null
        }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(Color(TerminalScheme.background))
            .padding(12.dp),
    ) {
        Text("user@nas:~$ ls", style = textStyle)
        Text("bin  etc  home  var", style = textStyle)
        Row {
            Text("user@nas:~$ ", style = textStyle)
            Text(
                " ",
                style = textStyle,
                modifier = Modifier.drawBehind {
                    if (blinkPhase != null && blinkPhase.value >= 0.5f) return@drawBehind
                    val thickness = 2.dp.toPx()
                    when (cursorStyle) {
                        TerminalCursorStyle.BLOCK -> drawRect(cursorColor)
                        TerminalCursorStyle.UNDERLINE ->
                            drawRect(cursorColor, Offset(0f, size.height - thickness), Size(size.width, thickness))
                        TerminalCursorStyle.BAR -> drawRect(cursorColor, size = Size(thickness, size.height))
                    }
                },
            )
        }
    }
}

/**
 * The SAF document's actual filename, not the opaque document id a `content://` URI's path segment
 * happens to be. Falls back to `null` instead of the raw URI, so the caller's own fallback is what
 * gets shown.
 */
internal fun displayNameForUri(context: Context, uriString: String): String? =
    runCatching {
        context.contentResolver.query(
            uriString.toUri(),
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

/**
 * The grid a session gets on this phone with [profile], upright and sideways, from the terminal's
 * own renderer and [terminalGrid], so it moves with the Font, size and line height as they change.
 * The space is the window less the status and navigation bars and the Key Row, keyboard hidden.
 * Sideways swaps the window's sides and keeps the status bar and Key Row: close, not exact, on a
 * phone whose navigation bar moves to the side.
 */
@Composable
private fun TerminalGridEstimate(profile: TerminalProfile) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val statusBar = WindowInsets.statusBars.getTop(density)
    val navigationBar = WindowInsets.navigationBars.getBottom(density)
    val keyRow = with(density) { KeyRowHeight.roundToPx() }
    val sides = with(density) { (TerminalSideInset * 2).roundToPx() }
    val renderer = remember(profile.fontFamily, profile.customFontUri, profile.fontSizeSp, profile.lineHeightMultiplier, density) {
        val typeface = resolveTerminalTypeface(context, TerminalFontFamily.fromStored(profile.fontFamily), profile.customFontUri)
        TerminalRenderer(with(density) { profile.fontSizeSp.sp.toPx() }.toInt(), typeface, profile.lineHeightMultiplier)
    }
    if (window.width == 0 || window.height == 0) return
    val short = minOf(window.width, window.height)
    val long = maxOf(window.width, window.height)
    val upright = terminalGrid(short - sides, long - statusBar - navigationBar - keyRow, renderer.fontWidth, renderer.fontLineSpacing)
    val sideways = terminalGrid(long - sides, short - statusBar - keyRow, renderer.fontWidth, renderer.fontLineSpacing)
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = "On this phone: ${upright.columns} columns by ${upright.rows} rows upright, " +
                "${sideways.columns} by ${sideways.rows} sideways, with the keyboard hidden"
        },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GridFigure("Upright", upright, Modifier.weight(1f))
        GridFigure("Sideways", sideways, Modifier.weight(1f))
    }
    Text(
        "Columns × rows on this phone, keyboard hidden.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun GridFigure(label: String, grid: TerminalGrid, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MachineText("${grid.columns} × ${grid.rows}", style = MaterialTheme.typography.titleMedium)
        }
    }
}
