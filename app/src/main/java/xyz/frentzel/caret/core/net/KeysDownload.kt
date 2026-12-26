package xyz.frentzel.caret.core.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

private const val TIMEOUT_MS = 15_000
private const val MAX_BYTES = 256 * 1024

/** Null unless [text] is a whole https address: over plain http anyone on the way could add their own Key. */
internal fun httpsUrl(text: String): URL? = runCatching {
    URI(text.trim()).takeIf { it.scheme.equals("https", ignoreCase = true) && !it.host.isNullOrEmpty() }?.toURL()
}.getOrNull()

/**
 * The text at [url]. Blocks. Follows redirects as [HttpURLConnection] does: never from https to http.
 * Sends nothing about the phone or the app beyond its name.
 */
internal fun download(url: URL): String {
    val connection = url.openConnection() as HttpURLConnection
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
        return out.toString("UTF-8")
    } finally {
        connection.disconnect()
    }
}
