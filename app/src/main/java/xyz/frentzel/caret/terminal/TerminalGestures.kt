package xyz.frentzel.caret.terminal

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import com.termux.terminal.TerminalEmulator
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val LONG_PRESS_TIMEOUT_MS = 500L

/** Only needs to tell a stationary long-press from a drag. */
private const val TOUCH_SLOP_PX = 24f

private enum class GestureMode { UNDECIDED, DRAG, PINCH, LONG_PRESS }

/**
 * One finger dragging scrolls the scrollback or turns the remote app's wheel; a long press starts a
 * selection, which follows the finger from there; a second finger turns the gesture into a font-resizing pinch; a tap
 * focuses the IME or forwards a click. Which of each pair happens is the caller's decision.
 *
 * Hand-rolled instead of layering `detectDragGestures`, `detectTransformGestures` and
 * `detectTapGestures` in separate `pointerInput` blocks. Each of those consumes the same one-finger
 * drag, since it reads as a pan to the transform detector too, so telling scrolling from pinching
 * needs one source of truth for how many fingers are down.
 *
 * Selection handles need no special case: each lives in its own `Popup`, a separate Android window,
 * so the platform routes a finger on one straight there and this never sees it.
 *
 * Every event, the down and each move, is claimed on `PointerEventPass.Initial` rather than the
 * default `Main` pass, which runs children first, because [TerminalInputCapture]'s invisible field
 * sits inside this area. Given the down, it won every long-press and raised its own "Paste / Select
 * all / Autofill" menu (`NoOpTextToolbar` hides that menu, not the gesture behind it). Given the
 * moves, it took a quick swipe for its own, and the terminal saw no movement: a flick that did
 * nothing (`LiveSessionScrollTest`).
 */
@Composable
fun Modifier.terminalGestures(
    onDrag: (dy: Float) -> Unit,
    /** Each new touch, before anything else: a scroll starts from a whole row, not last swipe's leftover. */
    onScrollStart: () -> Unit = {},
    onPinch: (scale: Float) -> Unit,
    onTap: (Offset) -> Unit,
    onLongPress: (Offset) -> Unit,
    /** The finger moving on after a long press: the selection follows it. */
    onLongPressDrag: (Offset) -> Unit = {},
    isMouseReportingActive: () -> Boolean = { false },
    onMouseClick: (Offset) -> Unit = {},
    onMouseWheel: (Offset, dy: Float) -> Unit = { _, _ -> },
): Modifier {
    // The handler below starts with the first touch and lives as long as the screen: read directly,
    // these would stay the ones of that moment, writing to a connection since replaced.
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnScrollStart by rememberUpdatedState(onScrollStart)
    val currentOnPinch by rememberUpdatedState(onPinch)
    val currentOnTap by rememberUpdatedState(onTap)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentOnLongPressDrag by rememberUpdatedState(onLongPressDrag)
    val currentIsMouseReportingActive by rememberUpdatedState(isMouseReportingActive)
    val currentOnMouseClick by rememberUpdatedState(onMouseClick)
    val currentOnMouseWheel by rememberUpdatedState(onMouseWheel)
    return pointerInput(Unit) {
        val minFlingVelocity = MIN_FLING_VELOCITY_DP_PER_S * density
        val maxFlingVelocity = MAX_FLING_VELOCITY_DP_PER_S * density
        coroutineScope {
        var fling: Job? = null

        /** Keeps a flick going, slowing as a list does, through [scroll], until it stops or a finger lands. */
        fun flingFrom(velocity: Velocity, scroll: (Float) -> Unit) {
            val vy = velocity.y.coerceIn(-maxFlingVelocity, maxFlingVelocity)
            if (abs(vy) < minFlingVelocity) return
            fling = launch {
                var last = 0f
                AnimationState(initialValue = 0f, initialVelocity = vy).animateDecay(exponentialDecay(FLING_FRICTION)) {
                    scroll(value - last)
                    last = value
                }
            }
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            down.consume()
            // A finger on the screen stops a fling, as it does in any list.
            fling?.cancel()
            currentOnScrollStart()
            val velocity = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            val pointer1 = down.id
            var pointer2: PointerId? = null
            var lastPos1 = down.position
            var pinchStartDistance = 0f
            var mode = GestureMode.UNDECIDED
            var extending = false
            var now = down.uptimeMillis

            // Once the remote app turns on mouse tracking, a tap is a click and a drag is the wheel,
            // not a button drag: tmux, less and vim all scroll on wheel events, and a drag means
            // "scroll" everywhere else on a phone. Holding still selects on the phone and pinching
            // still zooms, whatever the app does with its mouse. Checked once, at the down.
            val mouse = currentIsMouseReportingActive()
            fun scrollFrom(position: Offset): (Float) -> Unit =
                { dy -> if (mouse) currentOnMouseWheel(position, dy) else currentOnDrag(dy) }

            while (mode == GestureMode.UNDECIDED) {
                val remaining = LONG_PRESS_TIMEOUT_MS - (now - down.uptimeMillis)
                val event =
                    if (remaining <= 0) null
                    else withTimeoutOrNull(remaining) { awaitPointerEvent(PointerEventPass.Initial) }
                if (event == null) {
                    mode = GestureMode.LONG_PRESS
                    currentOnLongPress(down.position)
                    break
                }
                now = event.changes.first().uptimeMillis
                val pressed = event.changes.filter { it.pressed }

                if (pointer2 == null && pressed.size >= 2) {
                    // The first finger can already be up while two others are down (three-finger
                    // touch); that is no pinch this handler knows how to follow, so it ends here.
                    val p1 = pressed.firstOrNull { it.id == pointer1 } ?: return@awaitEachGesture
                    val p2 = pressed.first { it.id != pointer1 }
                    pointer2 = p2.id
                    pinchStartDistance = distanceBetween(p1.position, p2.position).coerceAtLeast(1f)
                    mode = GestureMode.PINCH
                    break
                }

                val change1 = event.changes.firstOrNull { it.id == pointer1 } ?: break
                velocity.addPosition(change1.uptimeMillis, change1.position)
                if (!change1.pressed) {
                    // Android took the touch away (a system gesture): Compose reports a lift already consumed.
                    if (change1.isConsumed) return@awaitEachGesture
                    if (mouse) currentOnMouseClick(change1.position) else currentOnTap(change1.position)
                    return@awaitEachGesture
                }
                if (change1.positionChange() != Offset.Zero) {
                    val travelled = distanceBetween(down.position, change1.position)
                    lastPos1 = change1.position
                    if (travelled > TOUCH_SLOP_PX) {
                        mode = GestureMode.DRAG
                        change1.consume()
                    }
                }
            }

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (mode) {
                    GestureMode.PINCH -> {
                        val p1 = event.changes.firstOrNull { it.id == pointer1 }
                        val p2 = event.changes.firstOrNull { it.id == pointer2 }
                        if (p1 == null || p2 == null || !p1.pressed || !p2.pressed) return@awaitEachGesture
                        val distance = distanceBetween(p1.position, p2.position).coerceAtLeast(1f)
                        if (pinchStartDistance > 0f) currentOnPinch(distance / pinchStartDistance)
                        pinchStartDistance = distance
                        p1.consume()
                        p2.consume()
                    }

                    GestureMode.DRAG -> {
                        val change1 = event.changes.firstOrNull { it.id == pointer1 }
                            ?: return@awaitEachGesture
                        velocity.addPosition(change1.uptimeMillis, change1.position)
                        if (!change1.pressed) {
                            if (!change1.isConsumed) flingFrom(velocity.calculateVelocity(), scrollFrom(change1.position))
                            return@awaitEachGesture
                        }
                        if (change1.positionChange() != Offset.Zero) {
                            scrollFrom(change1.position)(change1.position.y - lastPos1.y)
                            lastPos1 = change1.position
                            change1.consume()
                        }
                    }

                    GestureMode.LONG_PRESS -> {
                        if (event.changes.none { it.pressed }) return@awaitEachGesture
                        event.changes.forEach { it.consume() }
                        val held = event.changes.firstOrNull { it.id == pointer1 } ?: continue
                        extending = extending || distanceBetween(down.position, held.position) > TOUCH_SLOP_PX
                        if (extending) currentOnLongPressDrag(held.position)
                    }

                    GestureMode.UNDECIDED -> return@awaitEachGesture // unreachable: the loop above always exits with a decided mode
                }
            }
        }
        }
    }
}

/** Below this a lifted finger just stops; above the max a flick is capped (both per second). */
private const val MIN_FLING_VELOCITY_DP_PER_S = 400f
private const val MAX_FLING_VELOCITY_DP_PER_S = 8000f

/** How quickly a fling slows: higher stops sooner. */
private const val FLING_FRICTION = 2f

private fun distanceBetween(a: Offset, b: Offset): Float = hypot(a.x - b.x, a.y - b.y)

/** Whole rows in [remainderPx] and what is left over to carry into the next move event. */
fun dragRows(remainderPx: Float, cellHeightPx: Int): Pair<Int, Float> {
    val rows = (remainderPx / cellHeightPx).toInt()
    return rows to remainderPx - rows * cellHeightPx
}

/** Finger down (positive rows) shows older content, which is wheel up, as with the local scrollback. */
fun wheelButton(rows: Int): Int =
    if (rows > 0) TerminalEmulator.MOUSE_WHEELUP_BUTTON else TerminalEmulator.MOUSE_WHEELDOWN_BUTTON

/** Finger down (positive rows) shows older lines, which is ↑ on the alternate screen. */
fun arrowFor(rows: Int): Int =
    if (rows > 0) android.view.KeyEvent.KEYCODE_DPAD_UP else android.view.KeyEvent.KEYCODE_DPAD_DOWN
