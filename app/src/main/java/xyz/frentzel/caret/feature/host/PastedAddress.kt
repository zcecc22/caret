package xyz.frentzel.caret.feature.host

/** What a pasted address names: null [username] or [port] means it named none. */
internal data class PastedAddress(val hostname: String, val port: String?, val username: String?)

private const val SSH_URL = "ssh://"
private val SPACES = Regex("\\s+")

/**
 * Reads `[user@]host[:port]`, an `ssh://` URL, or an `ssh` command. Of its options, `-p` and `-l` are
 * taken over, and `-i` is passed over: which Key to use is chosen further down. Any other would be lost
 * without a word, so such a command isn't read at all.
 */
internal fun parsePastedAddress(text: String): PastedAddress? {
    val words = text.trim().split(SPACES)
    if (!words.first().equals("ssh", ignoreCase = true) || words.size == 1) return words.singleOrNull()?.let(::parseDestination)

    var destination: PastedAddress? = null
    var username: String? = null
    var port: String? = null
    val left = words.drop(1).iterator()
    while (left.hasNext()) {
        val word = left.next()
        if (!word.startsWith("-")) {
            // A second word is a command to run there, which Caret doesn't do.
            if (destination != null) return null
            destination = parseDestination(word) ?: return null
            continue
        }
        val value = word.drop(2).ifEmpty { if (left.hasNext()) left.next() else return null }
        when (word.take(2)) {
            "-p" -> port = (validPort(value) ?: return null).toString()
            "-l" -> username = value
            "-i" -> {}
            else -> return null
        }
    }
    // As ssh does: the option beats a port in the URL, and the name before the @ beats the option.
    return destination?.let { it.copy(port = port ?: it.port, username = it.username ?: username) }
}

private fun parseDestination(word: String): PastedAddress? {
    val url = word.startsWith(SSH_URL, ignoreCase = true)
    val address = if (url) word.drop(SSH_URL.length).removeSuffix("/") else word
    val username = address.substringBeforeLast('@', "")
    // A Password in a URL must not end up as part of the Username.
    if (':' in username || '/' in address) return null
    val rest = address.substringAfterLast('@')
    val bracketed = rest.startsWith("[")
    // More than one colon and no brackets is a bare IPv6 address.
    val hasPort = if (bracketed) "]:" in rest else rest.count { it == ':' } == 1
    val port = if (hasPort) (validPort(rest.substringAfterLast(':')) ?: return null).toString() else null
    val hostname = (if (hasPort) rest.substringBeforeLast(':') else rest).removePrefix("[").removeSuffix("]")
    if (hostname.isEmpty() || !isHostname(hostname)) return null
    return PastedAddress(hostname, port, username.ifEmpty { null })
}

/** False for what can't be a Hostname or an IP address: most likely a command or address not split up. */
internal fun isHostname(text: String): Boolean = text.trim().none { it.isWhitespace() || it in "@/" }
