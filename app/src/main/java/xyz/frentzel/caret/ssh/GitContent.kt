package xyz.frentzel.caret.ssh

import java.security.MessageDigest

/** The hash inside a Signature request: what the signed data must have. [algorithm] is JCA's name. */
internal data class SignedDigest(val algorithm: String, val hex: String) {
    fun matches(content: ByteArray): Boolean = MessageDigest.getInstance(algorithm).digest(content).toHex() == hex
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/**
 * A commit or tag Git is having signed, read from the very text the Signature covers: only made from
 * content that [SignedDigest.matches]. That proves what is signed, not that its words are true.
 */
internal data class GitContent(val kind: String, val facts: List<String>) {
    companion object {
        /** Null if [content] isn't a whole commit or tag, laid out as Git does. */
        fun parse(content: ByteArray): GitContent? {
            val text = content.toString(Charsets.UTF_8)
            val headers = text.substringBefore("\n\n", "").split('\n').ifEmpty { return null }
            val message = text.substringAfter("\n\n", "").trim().split('\n')
            val shown = shownText(message.first()) + if (message.size > 1) " (proven, more lines follow)" else " (proven)"
            return commit(headers, shown) ?: tag(headers, shown)
        }

        // Git's order is fixed, so a second author further down can't stand in for the first.
        private fun commit(headers: List<String>, message: String): GitContent? {
            if (headers.first().valueOf("tree") == null) return null
            val people = headers.drop(1).dropWhile { it.valueOf("parent") != null }
            val author = people.getOrNull(0)?.valueOf("author") ?: return null
            val committer = people.getOrNull(1)?.valueOf("committer") ?: return null
            return GitContent(
                "Git commit",
                listOfNotNull(
                    "Message: $message",
                    "Author: ${person(author)}",
                    "Committer: ${person(committer)}".takeIf { person(committer) != person(author) },
                ),
            )
        }

        private fun tag(headers: List<String>, message: String): GitContent? {
            if (headers.size < 4 || headers[0].valueOf("object") == null || headers[1].valueOf("type") == null) return null
            val name = headers[2].valueOf("tag") ?: return null
            val tagger = headers[3].valueOf("tagger") ?: return null
            return GitContent("Git tag", listOf("Tag: ${shownText(name)}", "Message: $message", "Tagger: ${person(tagger)}"))
        }

        private fun String.valueOf(header: String) = takeIf { it.startsWith("$header ") }?.substring(header.length + 1)

        /** Without the time and zone at the end. */
        private fun person(value: String) = shownText(value.replace(Regex(" \\d+ [+-]\\d{4}$"), ""))
    }
}
