package xyz.frentzel.caret.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import xyz.frentzel.caret.MainActivity
import xyz.frentzel.caret.R
import xyz.frentzel.caret.ssh.AwayNotice
import xyz.frentzel.caret.ssh.SignPrompt

private const val CHANNEL_ID = "session_alerts"

// Clear of the ids SessionService (1) and the terminal bell (2) post.
private const val NOTIFICATION_ID_BASE = 10_000

private const val RECOVERY_TIMEOUT_MS = 15_000L

private const val NOTICE_ID_BASE = 1_000_000
private const val REQUEST_ID_BASE = 2_000_000
private const val BELL_ID_BASE = 3_000_000

// Channels of their own, so each can be silenced in Android's settings.
private const val REQUEST_CHANNEL_ID = "signature_requests"
private const val BELL_CHANNEL_ID = "bell"

/** How long a Session's next request, or Bell, stays silent after one that made a sound. */
private const val QUIET_MS = 5 * 60_000L

// Longer than SignatureGate waits for the screen: only for one left behind by a killed process.
private const val REQUEST_TIMEOUT_MS = 90_000L

/**
 * Announces an unclean drop, and the reconnect that answers it. A banner when the app is
 * backgrounded - an Android 12+ toast from a background app is dropped silently - and a toast when
 * it isn't, where a banner over the user's own terminal would be noise. Also announces, in the
 * background only, a Signature that waits for the user ([awayNotice]) and a Bell ([rang]).
 */
open class SessionAlerts(
    private val context: Context,
    private val inForeground: () -> Boolean,
) {

    // Toast is main-thread-only; callers are on whatever thread
    // noticed the drop. Lazy: kotlinx-coroutines resolves Main.immediate when it is read, and the
    // JVM tests' no-op subclass never needs it.
    private val scope by lazy { CoroutineScope(Dispatchers.Main.immediate + SupervisorJob()) }

    private val alerted = ConcurrentHashMap.newKeySet<Long>()

    // open: SessionManagerTest substitutes a no-op subclass, since these post real notifications
    // and toasts through Dispatchers.Main.
    open fun dropped(sessionId: Long, label: String) {
        if (!alerted.add(sessionId)) return
        alert(
            notificationId(sessionId),
            sessionId,
            title = "$label disconnected",
            body = "Connection lost, reconnecting…",
            autoDismissMs = null,
            whileAlerted = true,
        )
    }

    /** Reconnecting ended without a connection: replaces what [dropped] said. */
    open fun stopped(sessionId: Long, label: String, reason: String) {
        if (sessionId !in alerted) return
        alert(
            notificationId(sessionId),
            sessionId,
            title = "$label stopped reconnecting",
            body = "$reason Tap to open the Session.",
            autoDismissMs = null,
            whileAlerted = true,
        )
    }

    open fun reconnected(sessionId: Long, label: String) {
        if (!alerted.remove(sessionId)) return
        alert(
            notificationId(sessionId),
            sessionId,
            title = "$label reconnected",
            body = "The Session is live again.",
            autoDismissMs = RECOVERY_TIMEOUT_MS,
        )
    }

    // Its own notification id, or a drop or reconnect banner for the same session replaces it unseen.
    open fun notice(sessionId: Long, label: String, message: String) {
        alert(
            NOTICE_ID_BASE + notificationId(sessionId),
            sessionId,
            title = message,
            body = label,
            autoDismissMs = RECOVERY_TIMEOUT_MS,
        )
    }

    // What follows is posted by whichever thread asks, and guarded by this object's lock.
    private val waiting = mutableSetOf<Long>()
    private val requested = mutableSetOf<Long>()
    private val quietUntil = mutableMapOf<Int, Long>()

    /**
     * For a Signature a server asks for while Caret is off the screen. One at a time per Session,
     * and after one that made a sound the next are silent for a while: a server can ask without end.
     * It only opens Caret, where the usual prompt asks; nothing can be approved from here. The command
     * is left for the prompt: it can hold a secret, and other apps and the lock screen show this.
     */
    open fun awayNotice(sessionId: Long, label: String, prompt: SignPrompt): AwayNotice = object : AwayNotice {
        private val id = REQUEST_ID_BASE + notificationId(sessionId)

        override fun begin(): Boolean = synchronized(this@SessionAlerts) {
            val manager = managerFor(REQUEST_CHANNEL_ID, "Signature requests", "Asks for you when a Server wants a Signature.")
            if (manager == null || !waiting.add(sessionId)) return false
            requested += sessionId
            manager.notify(id, requestNotification(prompt.title, silent = !mayAlert(id)).setTimeoutAfter(REQUEST_TIMEOUT_MS).build())
            true
        }

        override fun end(missed: Boolean): Unit = synchronized(this@SessionAlerts) {
            waiting -= sessionId
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (missed) {
                manager.notify(id, requestNotification("Missed: ${prompt.title}", silent = true).build())
            } else {
                requested -= sessionId
                manager.cancel(id)
            }
        }

        private fun requestNotification(title: String, silent: Boolean) =
            NotificationCompat.Builder(context, REQUEST_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_caret)
                .setSubText(label)
                .setContentTitle(title)
                .setContentText(prompt.subtitle)
                .setContentIntent(openSession(id, sessionId))
                .setAutoCancel(true)
                .setSilent(silent)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
    }

    /** A Bell. False if Caret is on the screen, or can't show it: the phone vibrates then. */
    open fun rang(sessionId: Long, label: String): Boolean {
        if (inForeground()) return false
        synchronized(this) {
            val manager = managerFor(BELL_CHANNEL_ID, "Bell", "Shows which Session rang the Bell in the background.") ?: return false
            val id = BELL_ID_BASE + notificationId(sessionId)
            val alerts = mayAlert(id)
            if (!alerts && manager.activeNotifications.any { it.id == id }) return true
            val bell = NotificationCompat.Builder(context, BELL_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_caret)
                .setContentTitle("$label rang the Bell")
                .setContentText("Tap to open the Session.")
                .setContentIntent(openSession(id, sessionId))
                .setAutoCancel(true)
                .setSilent(!alerts)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
            manager.notify(id, bell.build())
            return true
        }
    }

    /** The Session is on the screen. */
    open fun bellSeen(sessionId: Long): Unit = synchronized(this) { withdraw(BELL_ID_BASE + notificationId(sessionId)) }

    /** Caret is on the screen: missed requests have been seen, and the next may make a sound again. */
    open fun requestsSeen(): Unit = synchronized(this) {
        requested.forEach { withdraw(REQUEST_ID_BASE + notificationId(it)) }
        requested.clear()
    }

    private fun withdraw(id: Int) {
        quietUntil -= id
        context.getSystemService(NotificationManager::class.java)?.cancel(id)
    }

    private fun mayAlert(id: Int): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now < (quietUntil[id] ?: 0)) return false
        quietUntil[id] = now + QUIET_MS
        return true
    }

    /** Null if the user turned Caret's notifications, or this channel, off. */
    private fun managerFor(channelId: String, name: String, about: String): NotificationManager? {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return null
        if (!manager.areNotificationsEnabled()) return null
        manager.createNotificationChannel(
            NotificationChannel(channelId, name, NotificationManager.IMPORTANCE_HIGH).apply { description = about },
        )
        return manager.takeIf { it.getNotificationChannel(channelId)?.importance != NotificationManager.IMPORTANCE_NONE }
    }

    open fun forget(sessionId: Long) {
        alerted.remove(sessionId)
        bellSeen(sessionId)
        synchronized(this) {
            requested -= sessionId
            withdraw(REQUEST_ID_BASE + notificationId(sessionId))
        }
        scope.launch {
            context.getSystemService(NotificationManager::class.java)
                ?.run {
                    cancel(notificationId(sessionId))
                    cancel(NOTICE_ID_BASE + notificationId(sessionId))
                }
        }
    }

    /** [whileAlerted]: not if the Session was closed, or came back, before the main thread got here. */
    private fun alert(id: Int, sessionId: Long, title: String, body: String, autoDismissMs: Long?, whileAlerted: Boolean = false) {
        scope.launch {
            if (whileAlerted && sessionId !in alerted) return@launch
            val manager =
                context.getSystemService(NotificationManager::class.java) ?: return@launch
            if (inForeground()) {
                manager.cancel(id)
                Toast.makeText(context, title, Toast.LENGTH_LONG).show()
                return@launch
            }
            ensureChannel(manager)
            manager.notify(id, build(title, body, autoDismissMs, id, sessionId))
        }
    }

    private fun build(title: String, body: String, autoDismissMs: Long?, id: Int, sessionId: Long) =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_caret)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openSession(id, sessionId))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .apply { autoDismissMs?.let { setTimeoutAfter(it) } }
            .build()

    private fun openSession(id: Int, sessionId: Long): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_SESSIONS, true)
                .putExtra(MainActivity.EXTRA_SESSION_ID, sessionId)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CHANNEL_ID, "Session alerts", NotificationManager.IMPORTANCE_HIGH)
        channel.description = "Alerts when a Session drops and when it reconnects."
        manager.createNotificationChannel(channel)
    }

    private fun notificationId(sessionId: Long) = (NOTIFICATION_ID_BASE + sessionId).toInt()
}
