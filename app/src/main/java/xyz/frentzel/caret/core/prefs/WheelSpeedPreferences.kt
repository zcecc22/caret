package xyz.frentzel.caret.core.prefs

import android.content.Context
import androidx.core.content.edit

/**
 * How far a finger travels for one mouse-wheel step when the remote app takes mouse events (tmux
 * with `mouse on`, vim with `mouse=a`, htop). Each app scrolls its own number of lines per step, so
 * the right speed depends on the app: matching it makes the text follow the finger.
 */
enum class WheelSpeed(val label: String, val rowsPerStep: Int) {
    SLOW("A step per 5 rows (tmux)", 5),
    MEDIUM("A step per 3 rows (vim)", 3),
    FAST("A step per row", 1),
}

private const val KEY_WHEEL_SPEED = "wheel_speed"

object WheelSpeedPreferences {
    /** tmux by default: it scrolls 5 lines per step in copy mode, the commonest case on a server. */
    fun get(context: Context): WheelSpeed =
        sharedPrefs(context).getString(KEY_WHEEL_SPEED, null)
            ?.let { runCatching { WheelSpeed.valueOf(it) }.getOrNull() } ?: WheelSpeed.SLOW

    fun set(context: Context, speed: WheelSpeed) {
        sharedPrefs(context).edit { putString(KEY_WHEEL_SPEED, speed.name) }
    }
}
