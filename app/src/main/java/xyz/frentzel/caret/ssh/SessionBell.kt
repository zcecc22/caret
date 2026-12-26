package xyz.frentzel.caret.ssh

import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager

private const val BELL_VIBRATION_MS = 150L
private const val BELL_MIN_INTERVAL_MS = 1_000L

/**
 * The terminal Bell: a short vibration, at most one a second, since a burst of BELs (cat of a binary
 * file, a failing loop) would otherwise buzz for every one. [ringAway] shows it instead when Caret is
 * off the screen, where a vibration wouldn't say which Session rang.
 */
internal class SessionBell(private val context: Context, private val ringAway: () -> Boolean = { false }) {
    private val throttle = BellThrottle(BELL_MIN_INTERVAL_MS)

    fun ring() {
        if (!throttle.allow(SystemClock.elapsedRealtime())) return
        if (ringAway()) return
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        vibrator.vibrate(VibrationEffect.createOneShot(BELL_VIBRATION_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

/** Lets one event through per [minIntervalMs]; the rest of a burst is dropped. Not thread-safe. */
internal class BellThrottle(private val minIntervalMs: Long) {
    private var last: Long? = null

    fun allow(now: Long): Boolean {
        val previous = last
        if (previous != null && now - previous < minIntervalMs) return false
        last = now
        return true
    }
}
