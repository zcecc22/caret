package xyz.frentzel.caret.terminal

import com.termux.terminal.TerminalEmulator
import java.util.regex.Pattern

/**
 * The engine has no linkify logic, and `termux-shared`'s `TermuxUrlUtils` isn't a dependency and
 * only covers `scheme://` URLs anyway, so all three patterns here are written fresh.
 */
enum class LinkType { URL, IP, PATH }

/** From ([row], [startCol]) to ([endRow], [endCol]), both included: a link that wrapped covers several rows. */
data class TerminalLink(
    val type: LinkType,
    val text: String,
    val startCol: Int,
    val endCol: Int,
    val row: Int,
    val endRow: Int = row,
) {
    fun covers(row: Int, col: Int): Boolean =
        (row > this.row || (row == this.row && col >= startCol)) && (row < endRow || (row == endRow && col <= endCol))
}

// A practical subset in place of a ~30-scheme table: a match only ever goes to Intent.ACTION_VIEW,
// so any RFC 3986-shaped scheme is enough to be worth offering "Open" on. Its length is bounded, or
// a screen full of letters is searched to its end from each of them, on the main thread.
private val URL_PATTERN: Pattern = Pattern.compile("""[a-zA-Z][a-zA-Z0-9+.-]{0,30}://[^\s<>"'`]+""")

// Loose: octets aren't range-checked. A false positive makes a non-address tappable, which Copy or
// a failed Open recovers from; a missed real IP is worse for a feature that exists to tap the IP
// you are looking at.
private val IP_PATTERN: Pattern =
    Pattern.compile("""\b\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}(?::\d{1,5})?\b""")

// Bare absolute paths. The lookbehind keeps it from firing mid-URL, leaving the "/foo" in
// "http://host/foo" to URL_PATTERN.
private val PATH_PATTERN: Pattern = Pattern.compile("""(?<![\w/])/[\w.\-_/]+""")

/**
 * [match] without what belongs to the sentence around it: the full stop after a URL, the bracket
 * that closes "(see https://example.com)". A closing bracket stays when the link opened it, as
 * Wikipedia's do.
 */
internal fun trimLink(match: String): String {
    var end = match.length
    while (end > 0) {
        val last = match[end - 1]
        val opener = when (last) {
            ')' -> '('
            ']' -> '['
            '}' -> '{'
            else -> null
        }
        val stray = if (opener == null) last in ".,;:!?" else {
            val kept = match.substring(0, end)
            kept.count { it == last } > kept.count { it == opener }
        }
        if (!stray) break
        end--
    }
    return match.substring(0, end)
}

/** Every link on the line that external [row] is part of, in the order [linkAt] prefers them. */
fun findLinks(emulator: TerminalEmulator, row: Int): List<TerminalLink> {
    val line = logicalLineAt(emulator, row)
    if (line.text.isBlank()) return emptyList()

    val results = mutableListOf<TerminalLink>()
    fun collect(pattern: Pattern, type: LinkType) {
        val matcher = pattern.matcher(line.text)
        while (matcher.find()) {
            val text = trimLink(matcher.group())
            if (text.isEmpty()) continue
            val start = line.cellOf(matcher.start())
            val end = line.cellAfter(matcher.start() + text.length - 1)
            results += TerminalLink(type, text, start.column, end.column - 1, start.row, end.row)
        }
    }
    // URL first. A URL's own path segment also satisfies PATH_PATTERN, and linkAt takes the first
    // match containing the tapped cell, so ordering picks the more specific classification.
    collect(URL_PATTERN, LinkType.URL)
    collect(IP_PATTERN, LinkType.IP)
    collect(PATH_PATTERN, LinkType.PATH)
    return results
}

fun linkAt(emulator: TerminalEmulator, row: Int, col: Int): TerminalLink? =
    findLinks(emulator, row).firstOrNull { it.covers(row, col) }

/**
 * What "Open" may hand to `Intent.ACTION_VIEW`, or null when the link is copy-only.
 *
 * Only http and https. Terminal output is written by whatever runs on the remote host, so any other
 * scheme (`intent:`, `market:`, another app's deep link) would let that host offer to drive an app on
 * this phone behind a dialog that says "Open in browser". A bare IP gets `http://` the way an
 * address bar guesses; a path names a file on the remote host and is never openable here.
 */
fun TerminalLink.openableUri(): String? =
    when (type) {
        LinkType.IP -> "http://$text"
        LinkType.URL -> text.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        LinkType.PATH -> null
    }
