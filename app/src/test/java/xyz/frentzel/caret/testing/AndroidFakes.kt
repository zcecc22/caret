package xyz.frentzel.caret.testing

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.ExternalResource
import xyz.frentzel.caret.core.prefs.FakeSharedPreferences
import xyz.frentzel.caret.service.SessionAlerts

/**
 * Just enough of [Context] for the session code: a working prefs store, a [filesDir] for
 * `known_hosts`, and inert service starts. Anything else delegates to a `null` base and throws, so a
 * test that reaches further fails loudly instead of quietly.
 */
internal class FakeContext(private val filesDir: File) : ContextWrapper(null) {
    private val prefs = FakeSharedPreferences()
    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    override fun getFilesDir(): File = filesDir
    override fun getApplicationContext(): Context = this
    override fun getSystemService(name: String): Any? = null
    override fun startForegroundService(service: Intent): ComponentName? = null
    override fun startService(service: Intent): ComponentName? = null
}

/** [SessionAlerts] without notifications; [notices] keeps what would have been shown. */
internal class NoopSessionAlerts(
    context: Context,
    val notices: MutableList<String> = mutableListOf(),
) : SessionAlerts(context, inForeground = { false }) {
    override fun dropped(sessionId: Long, label: String) = Unit
    override fun reconnected(sessionId: Long, label: String) = Unit
    override fun forget(sessionId: Long) = Unit
    override fun notice(sessionId: Long, label: String, message: String) {
        notices += message
    }
}

/**
 * A real thread standing in for Android's main thread: [xyz.frentzel.caret.ssh.SshConnection] keeps
 * every terminal emulator call on `Dispatchers.Main`, which has no JVM implementation of its own.
 */
@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.DelicateCoroutinesApi::class)
class MainDispatcherRule : ExternalResource() {
    private lateinit var main: ExecutorCoroutineDispatcher

    override fun before() {
        main = newSingleThreadContext("test-main")
        Dispatchers.setMain(main)
    }

    override fun after() {
        Dispatchers.resetMain()
        main.close()
    }
}
