package xyz.frentzel.caret.terminal

import android.view.ViewConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import xyz.frentzel.caret.ui.design.ChromeMonoFontFamily

/**
 * The single key row under the terminal: [RowKey] in order, then a keyboard toggle pinned at the
 * right edge.
 *
 * Flat cells on a bg_1 strip with thin bg_2 dividers. The cells share the width equally, never
 * narrower than [MinCellWidth]; once they no longer fit, the row scrolls horizontally instead of
 * squeezing. The keyboard toggle sits outside the scroll: it is the only way back to the soft
 * keyboard once the IME has been dismissed, so it must never scroll out of reach.
 *
 * A latched modifier shows its label in the accent colour with an underline, and says "active" to
 * TalkBack, since colour alone would be invisible to it. The arrows auto-repeat while held.
 */
@Composable
fun KeyRow(
    ctrlLatched: Boolean,
    altLatched: Boolean,
    onCtrlToggle: () -> Unit,
    onAltToggle: () -> Unit,
    onSpecialKey: (keyCode: Int, extraModifiers: Int) -> Unit,
    onPaste: () -> Unit,
    keyboardVisible: Boolean,
    onKeyboardToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(RowHeight)
            .background(MaterialTheme.colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val keys = RowKey.entries
            val dividers = DividerWidth * (keys.size - 1)
            val cellWidth = maxOf(MinCellWidth, (maxWidth - dividers) / keys.size)
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                keys.forEachIndexed { index, key ->
                    if (index > 0) VerticalDivider(thickness = DividerWidth, color = dividerColor)
                    val latched = when (key.action) {
                        RowKeyAction.CtrlLatch -> ctrlLatched
                        RowKeyAction.AltLatch -> altLatched
                        else -> null
                    }
                    KeyCell(
                        key = key,
                        latched = latched,
                        width = cellWidth,
                        onTap = {
                            when (val action = key.action) {
                                is RowKeyAction.Special -> onSpecialKey(action.keyCode, action.extraModifiers)
                                RowKeyAction.CtrlLatch -> onCtrlToggle()
                                RowKeyAction.AltLatch -> onAltToggle()
                                RowKeyAction.Paste -> onPaste()
                            }
                        },
                        onRepeat = (key.action as? RowKeyAction.Special)
                            ?.takeIf { it.repeats }
                            ?.let { action -> { onSpecialKey(action.keyCode, action.extraModifiers) } },
                    )
                }
            }
        }
        VerticalDivider(thickness = DividerWidth, color = dividerColor)
        KeyboardToggle(
            visible = keyboardVisible,
            onClick = onKeyboardToggle,
            modifier = Modifier.width(ToggleWidth).fillMaxHeight(),
        )
    }
}

/**
 * One key. With [onRepeat], holding the key fires it after the system key-repeat timeout and then
 * at the repeat rate. A short tap fires once, on release; a hold that already repeated does not fire
 * again on release, or holding ↑ through five history entries would land on the sixth.
 */
@Composable
private fun KeyCell(
    key: RowKey,
    latched: Boolean?,
    width: Dp,
    onTap: () -> Unit,
    onRepeat: (() -> Unit)?,
) {
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // Plain holder, not state: only read in the click handler, never drawn.
    val repeatedThisPress = remember { BooleanArray(1) }

    if (onRepeat != null) {
        LaunchedEffect(pressed) {
            if (!pressed) return@LaunchedEffect
            repeatedThisPress[0] = false
            delay(ViewConfiguration.getKeyRepeatTimeout().toLong())
            while (true) {
                repeatedThisPress[0] = true
                onRepeat()
                delay(ViewConfiguration.getKeyRepeatDelay().toLong())
            }
        }
    }

    val active = latched == true
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(),
                role = Role.Button,
            ) {
                if (repeatedThisPress[0]) {
                    repeatedThisPress[0] = false
                } else {
                    haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                    onTap()
                }
            }
            .semantics {
                contentDescription = key.description
                if (latched != null) stateDescription = if (active) "active" else "inactive"
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = key.label,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = ChromeMonoFontFamily,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textDecoration = if (active) TextDecoration.Underline else null,
            maxLines = 1,
        )
    }
}

/**
 * Shows the soft keyboard, or hides it when it is already up. Focus is not visibility: the IME
 * shim stays focused for the whole session, so once the keyboard has been dismissed, tapping the
 * terminal requests focus on a field that already has it and brings nothing back. This is the way
 * back. The icon and the description swap with [visible].
 */
@Composable
private fun KeyboardToggle(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (visible) "Hide the keyboard" else "Show the keyboard" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (visible) Icons.Outlined.KeyboardHide else Icons.Outlined.Keyboard,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(IconSize),
        )
    }
}

/** The toggle on its own, floating over the terminal while a physical keyboard hides the row. */
@Composable
fun FloatingKeyboardToggle(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        KeyboardToggle(visible = visible, onClick = onClick, modifier = Modifier.size(ToggleWidth))
    }
}

private val RowHeight = 40.dp
private val MinCellWidth = 40.dp
private val ToggleWidth = 48.dp
private val IconSize = 20.dp
private val DividerWidth = 1.dp
