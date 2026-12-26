package xyz.frentzel.caret.core.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Timer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.schedule

private const val TIMEOUT_MS = 15_000

/** For the whole answer: a server that sends a little now and then never reaches [TIMEOUT_MS]. */
private const val LIMIT_MS = 60_000L
private const val MAX_BYTES = 256 * 1024

/** Null unless [text] is a whole https address: over plain http anyone on the way could add their own Key. */
internal fun httpsUrl(text: String): URL? = runCatching {
    URI(text.trim()).takeIf { it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrEmpty() }?.toURL()
}.getOrNull()

/**
 * The text at [url]. Blocks. Follows redirects as [HttpURLConnection] does: never from https to http.
 * Sends nothing about the phone or the app beyond its name.
 */
internal fun download(url: URL, limitMs: Long = LIMIT_MS): String {
    val connection = url.openConnection() as HttpURLConnection
    val late = AtomicBoolean(false)
    val timer = Timer("keys-download", true)
    timer.schedule(limitMs) {
        late.set(true)
        runCatching { connection.disconnect() }
    }
    try {
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "Caret")
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) throw IOException("The web server answered $status.")
        val out = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_BYTES) throw IOException("The File is too large to be a list of Public Keys.")
            }
        }
        // Cut off, it can look like the end of the File.
        if (late.get()) throw IOException("The web server took too long.")
        return out.toString("UTF-8")
    } catch (e: Exception) {
        throw if (late.get()) IOException("The web server took too long.", e) else e
    } finally {
        timer.cancel()
        connection.disconnect()
    }
}
