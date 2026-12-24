package xyz.frentzel.caret.testing

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.rules.ExternalResource

/**
 * A TCP relay between a client and [target]: the network between phone and server, with faults a
 * test switches on. Clients connect to [port].
 *
 * - [Mode.PASS] relays bytes both ways.
 * - [Mode.BLACKHOLE] stops relaying in both directions but keeps every socket open, as a NAT that
 *   forgot the mapping or a phone that changed networks does: neither end hears anything, ever.
 *   New connections are accepted and blackholed too.
 * - [reset] closes every open connection at once, as a router reboot does.
 *
 * [stalledPort] is a separate listener whose backlog is full and is never accepted from: on Linux
 * the kernel then drops a new SYN, so a connect to it hangs until the client's connect timeout.
 */
class FaultyLink(private val target: () -> Int) : ExternalResource() {
    enum class Mode { PASS, BLACKHOLE }

    @Volatile
    var mode = Mode.PASS

    private lateinit var listener: ServerSocket
    private val sockets = CopyOnWriteArrayList<Socket>()

    private var stalled: ServerSocket? = null
    private val stallFillers = CopyOnWriteArrayList<Socket>()

    val port: Int get() = listener.localPort

    override fun before() {
        listener = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        thread(isDaemon = true, name = "faulty-link-accept") {
            while (!listener.isClosed) {
                val client = runCatching { listener.accept() }.getOrNull() ?: break
                val upstream = runCatching { Socket(InetAddress.getLoopbackAddress(), target()) }.getOrElse {
                    client.close()
                    continue
                }
                sockets += client
                sockets += upstream
                pump(client.getInputStream(), upstream.getOutputStream())
                pump(upstream.getInputStream(), client.getOutputStream())
            }
        }
    }

    override fun after() {
        runCatching { listener.close() }
        reset()
        runCatching { stalled?.close() }
        stallFillers.forEach { runCatching { it.close() } }
    }

    /** Closes every relayed connection now. New ones are still accepted. */
    fun reset() {
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    /**
     * A port that never completes a TCP handshake: a backlog of one, filled by connections nobody
     * accepts, so the kernel drops further SYNs.
     */
    val stalledPort: Int
        get() {
            stalled?.let { return it.localPort }
            val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
            stalled = socket
            // Fill the accept queue (backlog + 1 on Linux) and the SYN queue behind it.
            repeat(4) {
                runCatching {
                    stallFillers += Socket().apply { connect(InetSocketAddress(InetAddress.getLoopbackAddress(), socket.localPort), 200) }
                }
            }
            return socket.localPort
        }

    private fun pump(from: InputStream, to: OutputStream) = thread(isDaemon = true, name = "faulty-link-pump") {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                // Blackholed bytes are read and dropped: the sender sees its writes succeed, as
                // over a dead path whose first hop still accepts packets.
                if (mode == Mode.PASS) {
                    to.write(buffer, 0, n)
                    to.flush()
                }
            }
        } catch (_: Exception) {
        } finally {
            // Only a real end (EOF, reset) closes the far side; a blackhole never does.
            if (mode == Mode.PASS) runCatching { to.close() }
        }
    }
}
