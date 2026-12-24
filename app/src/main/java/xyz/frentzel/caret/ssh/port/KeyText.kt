package xyz.frentzel.caret.ssh.port

private const val BYTE_ORDER_MARK = "\uFEFF"
private val PRIVATE_KEY_BLOCK = Regex("-----BEGIN ([A-Z0-9 ]*PRIVATE KEY)-----(.*?)-----END \\1-----", RegexOption.DOT_MATCHES_ALL)
private val WHITESPACE = Regex("\\s+")

/**
 * [text] as a key reader expects it. A pasted Key often comes with spaces around its lines, its line
 * breaks turned into spaces, or text around it, and `openssl ecparam` writes a parameter block first:
 * only the private key block is kept, one trimmed line per line. A PuTTY file keeps its lines as they
 * are, because its checksum covers the comment.
 */
fun keyFileText(text: String): String {
    val block = PRIVATE_KEY_BLOCK.find(text) ?: return text.removePrefix(BYTE_ORDER_MARK).trimStart()
    val (type, body) = block.destructured
    // Headers (Proc-Type, DEK-Info) and the blank line after them only mean something line by line.
    val lines = if (':' in body) body.trim().lines().map { it.trim() } else body.trim().split(WHITESPACE)
    return (listOf("-----BEGIN $type-----") + lines + "-----END $type-----").joinToString("\n", postfix = "\n")
}
