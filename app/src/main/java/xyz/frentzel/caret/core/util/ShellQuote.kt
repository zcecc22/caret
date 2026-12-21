package xyz.frentzel.caret.core.util

/**
 * Wraps [value] so a POSIX shell reads it as one literal token.
 *
 * The `'\''` dance closes the quote, emits an escaped quote outside it, and reopens: single quotes
 * cannot nest, and the four tokens concatenate with no whitespace between them.
 */
fun posixQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
