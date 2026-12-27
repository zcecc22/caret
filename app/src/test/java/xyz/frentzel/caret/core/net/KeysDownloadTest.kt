package xyz.frentzel.caret.core.net

import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Over plain http, which the app's [httpsUrl] never lets through: TLS itself is the platform's. */
class KeysDownloadTest {
    private val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
    private val requests = CopyOnWriteArrayList<String>()

    @After
    fun close() = server.close()

    private fun answer(response: String) = thread(isDaemon = true) {
        runCatching {
            server.accept().use { socket ->
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(socket.getInputStream().read().toChar())
                requests += head.toString()
                socket.getOutputStream().write(response.toByteArray())
            }
        }
    }

    private fun get() = download(URI("http://127.0.0.1:${server.localPort}/me.keys").toURL())

    @Test
    fun `the text is fetched, and the request says only Caret`() {
        answer("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nssh-ed25519 AAAA\n")
        assertEquals("ssh-ed25519 AAAA\n", get())
        assertTrue(requests.single(), "User-Agent: Caret\r\n" in requests.single())
    }

    @Test
    fun `an error page and an endless file are refused`() {
        answer("HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\nssh-ed25519 AAAA\n")
        assertEquals("The Web Server answered 404.", runCatching { get() }.exceptionOrNull()?.message)
        answer("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n" + "x".repeat(300_000))
        assertEquals("The File is too large to be a list of Public Keys.", runCatching { get() }.exceptionOrNull()?.message)
    }

    /** Sends [start], then a byte now and then for longer than any test waits. */
    private fun trickle(start: String) = thread(isDaemon = true) {
        runCatching {
            server.accept().use { socket ->
                val out = socket.getOutputStream()
                out.write(start.toByteArray())
                repeat(150) { out.write('x'.code); out.flush(); Thread.sleep(20) }
            }
        }
    }

    @Test
    fun `a server that never quite finishes is given up on, in the File or before it`() {
        for (start in listOf("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n", "HTTP/1.1 200 OK\r\nX-Slow: ")) {
            trickle(start)
            val slow = runCatching { download(URI("http://127.0.0.1:${server.localPort}/me.keys").toURL(), limitMs = 300) }
            assertEquals("The Web Server took too long.", slow.exceptionOrNull()?.message)
        }
    }
}
