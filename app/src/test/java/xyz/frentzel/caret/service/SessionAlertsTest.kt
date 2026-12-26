package xyz.frentzel.caret.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import xyz.frentzel.caret.MainActivity
import xyz.frentzel.caret.ssh.SignPrompt

private const val NAS = 7L
private const val WEB = 8L

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class SessionAlertsTest {
    private val manager = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
    private var onScreen = false
    private val alerts = SessionAlerts(RuntimeEnvironment.getApplication()) { onScreen }
    private val prompt = SignPrompt("Authentication Request", "git@github.com", "Command: git push\nRequested by: nas\nKey: laptop")

    private fun shown(): List<Notification> = manager.activeNotifications.map { it.notification }
    private fun Notification.text(key: String) = extras.getCharSequence(key)?.toString()
    private val Notification.title get() = text(Notification.EXTRA_TITLE)

    // What setSilent does: the group's other members, of which there are none, would make the sound.
    private val Notification.isSilent get() = groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY

    private fun request(session: Long = NAS) = alerts.awayNotice(session, "alice@nas:22", prompt)
    private fun later(minutes: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(minutes))

    @Test
    fun `a waiting request says what for but not the command, and opens its Session`() {
        val request = request()
        assertTrue(request.begin())
        val shown = shown().single()
        assertEquals("Authentication Request", shown.title)
        assertEquals("git@github.com", shown.text(Notification.EXTRA_TEXT))
        assertFalse("a command can hold a secret", shown.extras.toString().contains("git push"))
        assertEquals("alice@nas:22", shown.text(Notification.EXTRA_SUB_TEXT))
        assertFalse(shown.isSilent)
        assertNull("nothing can be approved from here", shown.actions)
        assertEquals(NAS, shadowOf(shown.contentIntent).savedIntent.getLongExtra(MainActivity.EXTRA_SESSION_ID, 0))
        request.end(missed = false)
        assertEquals(emptyList<Notification>(), shown())
    }

    @Test
    fun `a Session has one request waiting at a time`() {
        val first = request()
        assertTrue(first.begin())
        assertFalse(request().begin())
        assertTrue("another Session's", request(WEB).begin())
        first.end(missed = false)
        assertTrue(request().begin())
    }

    @Test
    fun `a server asking again and again makes one sound in five minutes, until Caret opens`() {
        fun silent(): Boolean {
            val request = request()
            assertTrue(request.begin())
            return shown().single().isSilent.also { request.end(missed = true) }
        }
        assertFalse(silent())
        repeat(3) { assertTrue(silent()) }
        later(minutes = 5)
        assertFalse(silent())
        assertTrue(silent())
        alerts.requestsSeen()
        assertFalse(silent())
    }

    @Test
    fun `a missed request stays, silently, until Caret opens`() {
        request().run { begin(); end(missed = true) }
        val shown = shown().single()
        assertEquals("Missed Authentication Request", shown.title)
        assertTrue(shown.isSilent)
        alerts.requestsSeen()
        assertEquals(emptyList<Notification>(), shown())
    }

    @Test
    fun `with notifications off, nothing waits`() {
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(request().begin())
        assertFalse(alerts.rang(NAS, "alice@nas:22"))
    }

    @Test
    fun `a Bell in the background says which Session rang, until it is opened`() {
        assertTrue(alerts.rang(NAS, "alice@nas:22"))
        assertTrue(alerts.rang(NAS, "alice@nas:22"))
        val shown = shown().single()
        assertEquals("alice@nas:22 rang the Bell", shown.title)
        assertFalse(shown.isSilent)
        assertEquals(NAS, shadowOf(shown.contentIntent).savedIntent.getLongExtra(MainActivity.EXTRA_SESSION_ID, 0))
        alerts.bellSeen(WEB)
        assertEquals(1, shown().size)
        alerts.bellSeen(NAS)
        assertEquals(emptyList<Notification>(), shown())
    }

    @Test
    fun `a Bell swiped away comes back silently within five minutes`() {
        alerts.rang(NAS, "alice@nas:22")
        manager.cancelAll()
        alerts.rang(NAS, "alice@nas:22")
        assertTrue(shown().single().isSilent)
        later(minutes = 5)
        alerts.rang(NAS, "alice@nas:22")
        assertFalse(shown().single().isSilent)
    }

    @Test
    fun `a Bell with Caret on the screen is no notification`() {
        onScreen = true
        assertFalse(alerts.rang(NAS, "alice@nas:22"))
        assertEquals(emptyList<Notification>(), shown())
    }

    @Test
    fun `closing the Session takes its notifications away`() {
        alerts.rang(NAS, "alice@nas:22")
        request().run { begin(); end(missed = true) }
        assertEquals(2, shown().size)
        alerts.forget(NAS)
        assertEquals(emptyList<Notification>(), shown())
    }
}
