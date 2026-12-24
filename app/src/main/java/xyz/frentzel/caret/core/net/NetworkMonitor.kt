package xyz.frentzel.caret.core.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/**
 * Tells [SessionManager][xyz.frentzel.caret.ssh.SessionManager] when the phone's default network
 * changed: Wi-Fi to cellular, a new Wi-Fi, or a network back after none. A TCP connection made over
 * the old network may now be dead without either end being told, so sessions are probed at once
 * instead of waiting for the missed keepalives.
 */
fun interface NetworkMonitor {
    /** Starts calling [onChange] (from any thread) until the returned handle is closed. */
    fun start(onChange: () -> Unit): AutoCloseable

    /** Whether the phone has any network now, internet behind it or not. */
    fun isOnline(): Boolean = true

    companion object {
        /** Never reports a change: the JVM tests' default. */
        val NONE = NetworkMonitor { AutoCloseable {} }
    }
}

/** [NetworkMonitor] on [ConnectivityManager]'s default-network callback. */
class AndroidNetworkMonitor(private val context: Context) : NetworkMonitor {
    override fun isOnline(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork != null } ?: true

    override fun start(onChange: () -> Unit): AutoCloseable {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return AutoCloseable {}
        val callback = object : ConnectivityManager.NetworkCallback() {
            // The callback reports the current default network once on registration: that alone
            // is not a change.
            private var current: Network? = null
            private var lostSinceCurrent = false

            override fun onAvailable(network: Network) {
                val changed = (current != null && network != current) || lostSinceCurrent
                current = network
                lostSinceCurrent = false
                if (changed) onChange()
            }

            override fun onLost(network: Network) {
                if (network == current) lostSinceCurrent = true
            }
        }
        manager.registerDefaultNetworkCallback(callback)
        return AutoCloseable { runCatching { manager.unregisterNetworkCallback(callback) } }
    }
}
