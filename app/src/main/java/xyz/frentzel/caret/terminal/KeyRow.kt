package xyz.frentzel.caret.terminal

import android.view.ViewConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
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
 * The Key Row's sizes: those of HeliBoard's rounded theme (v4.2, default settings), so the ten keys
 * sit straight above Q to P of a keyboard drawn the same way. HeliBoard derives them from the
 * window, so this does too; Caret cannot read its settings. Tablets lay letters out differently.
 */
internal data class KeyRowMetrics(val horizontalGap: Dp, val verticalGap: Dp, val keyHeight: Dp) {
    val rowHeight: Dp get() = keyHeight + verticalGap

    companion object {
        fun of(windowWidth: Dp, windowHeight: Dp): KeyRowMetrics {
            val sideways = windowWidth > windowHeight
            // The whole keyboard, then what its paddings and four rows leave for one key.
            val keyboard =
                if (sideways) maxOf(176.dp, windowHeight * 0.45f)
                else maxOf(minOf(205.6.dp, windowHeight * 0.46f), windowWidth * 0.618f)
            val padding = keyboard * (if (sideways) 0.02727f else 0.02335f + 0.04669f)
            val verticalGap = keyboard * (if (sideways) 0.0485f else 0.03527f)
            return KeyRowMetrics(
                horizontalGap = windowWidth * (if (sideways) 0.0092f else 0.01089f),
                verticalGap = verticalGap,
                keyHeight = (keyboard - padding + verticalGap) / 4 - verticalGap,
            )
        }
    }
}

@Composable
private fun rememberKeyRowMetrics(): KeyRowMetrics {
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return remember(window, density) { with(density) { KeyRowMetrics.of(window.width.toDp(), window.height.toDp()) } }
}

/**
 * The single key row under the terminal: [sessionKey], then [RowKey] in order, ten equal columns
 * from edge to edge, one above each letter of the keyboard's top row ([KeyRowMetrics]).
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
    modifier: Modifier = Modifier,
    /** The first key, a [KeyCap] of its own. */
    sessionKey: @Composable () -> Unit = {},
    /** False while the session isn't connected: the keys dim and send nothing; the session key still works. */
    keysEnabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .height(rememberKeyRowMetrics().rowHeight),
    ) {
        Box(Modifier.weight(1f).fillMaxHeight()) { sessionKey() }
        RowKey.entries.forEach { key ->
            KeyCell(
                key = key,
                latched = when (key.action) {
                    RowKeyAction.CtrlLatch -> ctrlLatched
                    RowKeyAction.AltLatch -> altLatched
                    else -> null
                },
                modifier = Modifier.weight(1f).fillMaxHeight().alpha(if (keysEnabled) 1f else DisabledKeyAlpha),
                onTap = {
                    if (keysEnabled) when (val action = key.action) {
                        is RowKeyAction.Special -> onSpecialKey(action.keyCode, action.extraModifiers)
                        RowKeyAction.CtrlLatch -> onCtrlToggle()
                        RowKeyAction.AltLatch -> onAltToggle()
                    }
                },
                onRepeat = (key.action as? RowKeyAction.Special)
                    ?.takeIf { it.repeats && keysEnabled }
                    ?.let { action -> { onSpecialKey(action.keyCode, action.extraModifiers) } },
            )
        }
    }
}

/**
 * One key of the row: the touch target is the whole column, as on a keyboard, and the cap is drawn
 * inside it. [modifier] carries the press handling and semantics, [interactionSource] its presses.
 */
@Composable
fun KeyCap(
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    content: @Composable BoxScope.() -> Unit,
) {
    val metrics = rememberKeyRowMetrics()
    Box(modifier.fillMaxSize().padding(horizontal = metrics.horizontalGap / 2, vertical = metrics.verticalGap / 2)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(KeyShape)
                .background(color)
                .indication(interactionSource, ripple()),
            contentAlignment = Alignment.Center,
            content = content,
        )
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
    modifier: Modifier,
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
        Modifier.clickable(interactionSource = interactionSource, indication = null, role = Role.Button, onClick = tap)
    } else {
        Modifier
            .pointerInput(Unit) {
                val stepPx = RepeatSpeedStep.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val pressed = PressInteraction.Press(down.position)
                    interactionSource.tryEmit(pressed)
                    var dragPx = 0f
                    var repeated = false
                    var lifted = false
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
                            // Android taking the touch away (a system gesture) is a lift already consumed.
                            if (!change.pressed) {
                                lifted = !change.isConsumed
                                change.consume()
                                break
                            }
                            change.consume()
                            dragPx = distanceOutside(change.position, size.width.toFloat(), size.height.toFloat())
                        }
                    } finally {
                        repeater.cancel()
                        interactionSource.tryEmit(PressInteraction.Release(pressed))
                    }
                    if (lifted && !repeated) tap()
                }
            }
            .semantics {
                role = Role.Button
                onClick { tap(); true }
            }
    }

    val active = latched == true
    val colors = MaterialTheme.colorScheme
    KeyCap(
        interactionSource = interactionSource,
        modifier = modifier
            .then(press)
            .semantics {
                contentDescription = key.description
                if (latched != null) stateDescription = if (active) "active" else "inactive"
            },
        color = if (active) colors.tertiary.copy(alpha = 0.22f) else colors.surfaceContainerHighest,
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
    RowKey.LEFT -> R.drawable.ic_sym_key_left
    RowKey.RIGHT -> R.drawable.ic_sym_key_right
    RowKey.UP -> R.drawable.ic_sym_key_up
    RowKey.DOWN -> R.drawable.ic_sym_key_down
}

private const val DisabledKeyAlpha = 0.38f
private val KeyShape = RoundedCornerShape(10.dp)
private val KeyIconSize = 22.dp

/** How far the finger must drag from a held key for each step up in repeat speed. */
private val RepeatSpeedStep = 48.dp

/** Three times the usual 20 a second: a long line in under two seconds, and still possible to stop on a word. */
private const val MAX_REPEAT_SPEEDUP = 3f
private const val MIN_REPEAT_INTERVAL_MS = 16L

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
