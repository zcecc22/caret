package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.wire.SshPublicKey

private const val MAX_KEYS = 200

/** What a check can read back from a server. */
private const val MAX_BYTES = 256 * 1024

/** One line of an `authorized_keys` file. [options] is what limits it, or null (`from="10.0.0.0/8"`, `restrict`). */
internal data class AuthorizedKey(val key: SshPublicKey, val options: String?, val comment: String?) {
    fun line(): String = listOfNotNull(options, key.line(comment)).joinToString(" ")
}

/** A whole `authorized_keys` file: [text] as it goes on the server, and every Key it lets in. */
internal class AuthorizedKeys private constructor(val text: String, val keys: List<AuthorizedKey>) {
    companion object {
        /**
         * Throws [IllegalArgumentException], worded for the user, unless every line is a Key, a comment
         * or empty: whatever else was on the Clipboard must not replace the Keys of a server, and nothing goes unreviewed.
         */
        fun parse(content: String): AuthorizedKeys {
            require(content.toByteArray().size <= MAX_BYTES) { "This is too long to be a list of Public Keys." }
            val lines = content.removePrefix("\uFEFF").lines().map { it.trim() }
            val keys = lines.mapIndexedNotNull { i, line ->
                if (line.isEmpty() || line.startsWith("#")) null
                else requireNotNull(parseLine(line)) { "Line ${i + 1} is not a Public Key Caret knows, so nothing can be installed." }
            }
            require(keys.isNotEmpty()) { "There are no Public Keys in it." }
            require(keys.size <= MAX_KEYS) { "There are more than $MAX_KEYS Public Keys in it." }
            return AuthorizedKeys(lines.dropLastWhile { it.isEmpty() }.joinToString("\n", postfix = "\n"), keys)
        }

        /** One line of a server's own file, or null if it isn't a Key. */
        internal fun parseLine(line: String): AuthorizedKey? {
            // One line to Caret must be one line to the server.
            if (line.any { it.isISOControl() && it != '\t' }) return null
            // sshd skips only spaces and tabs.
            if (line.firstOrNull()?.isWhitespace() != false) return null
            keyOf(line)?.let { return AuthorizedKey(it, null, commentOf(line)) }
            val end = endOfOptions(line) ?: return null
            val rest = line.substring(end).trim(' ', '\t')
            if (rest.firstOrNull()?.isWhitespace() != false) return null
            return keyOf(rest)?.let { AuthorizedKey(it, line.substring(0, end), commentOf(rest)) }
        }

        // A Certificate isn't accepted in this file, only the Key of the CA behind it.
        private fun keyOf(text: String) = SshPublicKey.fromLine(text)?.takeIf { !it.isCertificate }

        private fun commentOf(text: String) = text.split(Regex("\\s+"), limit = 3).getOrNull(2)

        /** The first space or tab outside quotes, and no other blank, as sshd reads it: `\"` doesn't end a quote. */
        private fun endOfOptions(line: String): Int? {
            var quoted = false
            var i = 0
            while (i < line.length) {
                when {
                    line[i] == '\\' && line.getOrNull(i + 1) == '"' -> i++
                    line[i] == '"' -> quoted = !quoted
                    !quoted && (line[i] == ' ' || line[i] == '\t') -> return i
                }
                i++
            }
            return null
        }
    }
}
