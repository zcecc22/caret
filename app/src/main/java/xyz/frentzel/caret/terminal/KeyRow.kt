package xyz.frentzel.caret.terminal

import android.view.ViewConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import xyz.frentzel.caret.R

/**
 * The single key row under the terminal: [RowKey] in order, then a keyboard toggle pinned at the
 * right edge.
 *
 * Flat cells on a bg_1 strip with thin bg_2 dividers. The cells share the width equally, never
 * narrower than [MinCellWidth]; once they no longer fit, the row scrolls horizontally instead of
 * squeezing. The keyboard toggle sits outside the scroll: it is the only way back to the soft
 * keyboard once the IME has been dismissed, so it must never scroll out of reach.
 *
 * A latched modifier is tinted in the accent colour, label and cap, and says "active" to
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
    leading: (@Composable () -> Unit)? = null,
    /** False while the session isn't connected: the keys dim and send nothing; the pill and toggle still work. */
    keysEnabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(KeyRowHeight)
            .background(MaterialTheme.colorScheme.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            // Fixed like the toggle: the session pill never scrolls away with the keys.
            Box(Modifier.fillMaxHeight().padding(start = KeyStripPadding, top = 5.dp, bottom = 5.dp)) { leading() }
        }
        BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxHeight()) {
            val keys = RowKey.entries
            // The keyboard button takes one cell too, so it is the same cap as every key.
            val cellWidth = maxOf(MinCellWidth, (maxWidth - KeyStripPadding * 2) / (keys.size + 1))
            Row(Modifier.fillMaxSize().padding(end = KeyStripPadding), verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = KeyStripPadding)
                    .alpha(if (keysEnabled) 1f else DisabledKeyAlpha),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                keys.forEach { key ->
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
                            if (keysEnabled) when (val action = key.action) {
                                is RowKeyAction.Special -> onSpecialKey(action.keyCode, action.extraModifiers)
                                RowKeyAction.CtrlLatch -> onCtrlToggle()
                                RowKeyAction.AltLatch -> onAltToggle()
                                RowKeyAction.Paste -> onPaste()
                            }
                        },
                        onRepeat = (key.action as? RowKeyAction.Special)
                            ?.takeIf { it.repeats && keysEnabled }
                            ?.let { action -> { onSpecialKey(action.keyCode, action.extraModifiers) } },
                    )
                }
            }
            KeyboardToggle(
                visible = keyboardVisible,
                onClick = onKeyboardToggle,
                // Pinned outside the scroll, but the same cap as the keys: cell width, padding, shape.
                modifier = Modifier
                    .width(cellWidth)
                    .fillMaxHeight()
                    .padding(horizontal = 1.dp, vertical = 5.dp)
                    .clip(KeyShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                iconSize = KeyIconSize,
            )
            }
        }
    }
}

/**
 * One key. With [onRepeat], holding the key fires it after the system key-repeat timeout and then
 * at the repeat rate; dragging the finger away from the key while holding speeds the repeat up
 * with the distance ([repeatIntervalMs]), as ShellFish does, so ← can cross a long line quickly
 * and creep again when the finger comes back. A short tap fires once, on release; a hold that
 * already repeated does not fire again on release, or holding ↑ through five history entries
 * would land on the sixth.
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
    val scope = rememberCoroutineScope()
    val currentTap by rememberUpdatedState(onTap)
    val currentRepeat by rememberUpdatedState(onRepeat)
    val tap: () -> Unit = {
        // A latching key (^ ⌥) says which way it went, so an armed Ctrl can be felt.
        haptics.performHapticFeedback(
            when (latched) {
                null -> HapticFeedbackType.KeyboardTap
                true -> HapticFeedbackType.ToggleOff
                false -> HapticFeedbackType.ToggleOn
            },
        )
        currentTap()
    }

    val press: Modifier = if (onRepeat == null) {
        Modifier.clickable(interactionSource = interactionSource, indication = ripple(), role = Role.Button, onClick = tap)
    } else {
        Modifier
            .indication(interactionSource, ripple())
            .pointerInput(Unit) {
                val stepPx = RepeatSpeedStep.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // Consumed throughout, so the strip's horizontal scroll never takes the drag.
                    down.consume()
                    val pressed = PressInteraction.Press(down.position)
                    interactionSource.tryEmit(pressed)
                    var dragPx = 0f
                    var repeated = false
                    val repeater = scope.launch {
                        delay(ViewConfiguration.getKeyRepeatTimeout().toLong())
                        while (isActive) {
                            repeated = true
                            currentRepeat?.invoke()
                            delay(repeatIntervalMs(dragPx, stepPx, ViewConfiguration.getKeyRepeatDelay().toLong()))
                        }
                    }
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            dragPx = distanceOutside(change.position, size.width.toFloat(), size.height.toFloat())
                            if (!change.pressed) break
                        }
                    } finally {
                        repeater.cancel()
                        interactionSource.tryEmit(PressInteraction.Release(pressed))
                    }
                    if (!repeated) tap()
                }
            }
            .semantics {
                role = Role.Button
                onClick { tap(); true }
            }
    }

    val active = latched == true
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            // A rounded cap on the strip; a latched modifier is tinted in the accent.
            .padding(horizontal = 1.dp, vertical = 5.dp)
            .clip(KeyShape)
            .background(if (active) colors.tertiary.copy(alpha = 0.22f) else colors.surfaceContainerHighest)
            .then(press)
            .semantics {
                contentDescription = key.description
                if (latched != null) stateDescription = if (active) "active" else "inactive"
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(key.icon()),
            contentDescription = null,
            tint = if (active) colors.tertiary else colors.onSurface,
            modifier = Modifier.size(KeyIconSize),
        )
    }
}

/**
 * Every key is a vector icon, so all draw at one size and weight on any phone: text glyphs like ⇥
 * fall back to whatever font has them and come out small. Material Symbols, plus Caret's own ⎋.
 */
private fun RowKey.icon(): Int = when (this) {
    RowKey.ESC -> R.drawable.ic_key_escape
    RowKey.TAB -> R.drawable.ic_sym_keyboard_tab
    RowKey.SHIFT_TAB -> R.drawable.ic_sym_keyboard_tab_rtl
    RowKey.CTRL -> R.drawable.ic_sym_keyboard_control_key
    RowKey.ALT -> R.drawable.ic_sym_keyboard_option_key
    RowKey.PASTE -> R.drawable.ic_sym_content_paste
    RowKey.LEFT -> R.drawable.ic_sym_key_left
    RowKey.RIGHT -> R.drawable.ic_sym_key_right
    RowKey.UP -> R.drawable.ic_sym_key_up
    RowKey.DOWN -> R.drawable.ic_sym_key_down
}

/**
 * Shows the soft keyboard, or hides it when it is already up. Focus is not visibility: the IME
 * shim stays focused for the whole session, so once the keyboard has been dismissed, tapping the
 * terminal requests focus on a field that already has it and brings nothing back. This is the way
 * back. The icon and the description swap with [visible].
 */
@Composable
private fun KeyboardToggle(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, iconSize: Dp = IconSize) {
    Box(
        modifier = modifier
            .clickable(role = Role.Button, indication = ripple(), interactionSource = null, onClick = onClick)
            .semantics { contentDescription = if (visible) "Hide the keyboard" else "Show the keyboard" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(if (visible) R.drawable.ic_sym_keyboard_hide else R.drawable.ic_key_keyboard_show),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(iconSize),
        )
    }
}

/** The toggle on its own, floating over the terminal while a physical keyboard hides the row. */
@Composable
fun FloatingKeyboardToggle(visible: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(modifier = modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        KeyboardToggle(visible = visible, onClick = onClick, modifier = Modifier.size(FloatingToggleSize))
    }
}

internal val KeyRowHeight = 44.dp
private const val DisabledKeyAlpha = 0.38f
private val KeyStripPadding = 4.dp
private val KeyShape = RoundedCornerShape(8.dp)
// Ten keys and the keyboard button, eleven cells, fit beside the session pill on a 412dp phone;
// narrower screens scroll the keys (the button stays pinned).
private val MinCellWidth = 28.dp
private val KeyIconSize = 18.dp
private val FloatingToggleSize = 48.dp
private val IconSize = 20.dp

/** How far the finger must drag from a held key for each step up in repeat speed. */
private val RepeatSpeedStep = 24.dp
private const val MAX_REPEAT_SPEEDUP = 8f
private const val MIN_REPEAT_INTERVAL_MS = 8L

/**
 * The wait between repeats of a held key: the system rate ([baseMs]) while the finger is on the
 * key, one step faster for every [stepPx] it has dragged away, at most [MAX_REPEAT_SPEEDUP] times.
 */
internal fun repeatIntervalMs(dragPx: Float, stepPx: Float, baseMs: Long): Long {
    val speedup = (1f + dragPx.coerceAtLeast(0f) / stepPx).coerceAtMost(MAX_REPEAT_SPEEDUP)
    return (baseMs / speedup).toLong().coerceAtLeast(MIN_REPEAT_INTERVAL_MS)
}

/** How far [position] lies outside a [width] by [height] box at the origin; 0 inside it. */
internal fun distanceOutside(position: Offset, width: Float, height: Float): Float {
    val dx = maxOf(0f, -position.x, position.x - width)
    val dy = maxOf(0f, -position.y, position.y - height)
    return kotlin.math.hypot(dx, dy)
}
