package xyz.frentzel.caret.ssh

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import xyz.frentzel.caret.R
import xyz.frentzel.caret.core.prefs.BellMode
import xyz.frentzel.caret.core.prefs.BellPreferences

private const val BELL_CHANNEL_ID = "bell"
private const val BELL_NOTIFICATION_ID = 2
private const val BELL_VIBRATION_MS = 150L
private const val BELL_MIN_INTERVAL_MS = 1_000L

/** What the terminal Bell does: vibrate, notify or nothing, as Settings says, at most once a second. */
internal class SessionBell(private val context: Context) {
    private val throttle = BellThrottle(BELL_MIN_INTERVAL_MS)

    // A plain SharedPreferences read, so no dispatcher hop despite running on Main. At most one
    // bell a second: a burst of BELs (cat of a binary file, a failing loop) would otherwise vibrate
    // or post a notification for every one.
    fun ring() {
        if (!throttle.allow(SystemClock.elapsedRealtime())) return
        when (BellPreferences.get(context)) {
            BellMode.SILENT -> {}
            BellMode.VIBRATE -> vibrate()
            BellMode.NOTIFY -> notifyUser()
        }
    }

    private fun vibrate() {
        val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator ?: return
        vibrator.vibrate(VibrationEffect.createOneShot(BELL_VIBRATION_MS, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    // The one call needing POST_NOTIFICATIONS, which MainActivity requests up front. Denied,
    // notify() still doesn't throw on API 33+; it just shows nothing.
    private fun notifyUser() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(BELL_CHANNEL_ID) == null) {
            val channel = NotificationChannel(BELL_CHANNEL_ID, "Terminal Bell", NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Alerts when a connected Session rings the terminal Bell."
            manager.createNotificationChannel(channel)
        }
        val notification =
            NotificationCompat.Builder(context, BELL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_caret)
                .setContentTitle("Terminal Bell")
                .setContentText("A connected Session rang the Bell.")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        manager.notify(BELL_NOTIFICATION_ID, notification)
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
