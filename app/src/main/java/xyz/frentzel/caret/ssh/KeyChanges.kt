package xyz.frentzel.caret.ssh

import xyz.frentzel.caret.ssh.wire.SshPublicKey

internal enum class KeyAction { ADD, REMOVE, REPLACE }

/**
 * What to do to a server's file with [keys]. Files are "raw" here, a character for each byte, so every
 * line that isn't meant goes back as it was, whatever its encoding.
 */
internal class KeyEdit(val action: KeyAction, val keys: AuthorizedKeys) {
    fun applyTo(raw: String): String = when (action) {
        KeyAction.REPLACE -> keys.text.toRaw()
        KeyAction.ADD -> {
            val there = CurrentKeys(raw.fromRaw()).keys.map { it.key }.toSet()
            val lines = keys.keys.filter { it.key !in there }.joinToString("") { it.line() + "\n" }
            if (lines.isEmpty() || raw.isEmpty() || raw.endsWith("\n")) raw + lines.toRaw() else raw + "\n" + lines.toRaw()
        }
        KeyAction.REMOVE -> {
            val gone = keys.keys.map { it.key }.toSet()
            raw.split('\n').filterNot { line -> CurrentKeys(line.fromRaw()).keys.any { it.key in gone } }.joinToString("\n")
        }
    }

    /** Whether a Key to add is there already, but limited by options this edit leaves as they are. */
    fun leavesLimits(raw: String): Boolean = action == KeyAction.ADD &&
        CurrentKeys(raw.fromRaw()).keys.any { there -> there.options != null && keys.keys.any { it.key == there.key && it.options != there.options } }

    fun changesTo(raw: String) = KeyChanges.between(CurrentKeys(raw.fromRaw()), CurrentKeys(applyTo(raw).fromRaw()))
}

internal fun String.toRaw(): String = String(toByteArray(), Charsets.ISO_8859_1)

internal fun String.fromRaw(): String = String(toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)

/**
 * What an `authorized_keys` file on a server holds now. Unlike [AuthorizedKeys] it may hold anything:
 * [unknown] are the lines that are neither a Key Caret knows, nor empty, nor a comment.
 */
internal class CurrentKeys(text: String) {
    val keys: List<AuthorizedKey>
    val unknown: List<String>

    init {
        // Only the blanks sshd skips: a line it doesn't read must not count as a Key.
        val lines = text.split('\n').map { it.trim(' ', '\t', '\r') }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val read = lines.map { it to AuthorizedKeys.parseLine(it) }
        keys = read.mapNotNull { it.second }
        unknown = read.filter { it.second == null }.map { it.first }
    }
}

/** What changing a server's Keys does. A Key is itself whatever its name; its options count, as they limit it. */
internal class KeyChanges private constructor(
    val added: List<AuthorizedKey>,
    val removed: List<AuthorizedKey>,
    /** The same Key with other options: before, and after. */
    val changed: List<Pair<AuthorizedKey, AuthorizedKey>>,
    val unknownRemoved: List<String>,
) {
    val removals: Int get() = removed.size + unknownRemoved.size
    val none: Boolean get() = added.isEmpty() && changed.isEmpty() && removals == 0

    companion object {
        fun between(current: CurrentKeys, new: CurrentKeys): KeyChanges {
            val before = current.keys.groupBy { it.key }
            val after = new.keys.groupBy { it.key }
            fun options(entries: List<AuthorizedKey>) = entries.map { it.options }.toSet()
            fun only(these: Map<SshPublicKey, List<AuthorizedKey>>, others: Map<SshPublicKey, List<AuthorizedKey>>) =
                these.filterKeys { it !in others }.values.map { it.first() }
            return KeyChanges(
                added = only(after, before),
                removed = only(before, after),
                changed = before.mapNotNull { (key, old) ->
                    val now = after[key]?.takeIf { options(it) != options(old) } ?: return@mapNotNull null
                    // The entries that differ, if the Key is there more than once.
                    (old.firstOrNull { it.options !in options(now) } ?: old.first()) to (now.firstOrNull { it.options !in options(old) } ?: now.first())
                },
                unknownRemoved = current.unknown - new.unknown.toSet(),
            )
        }
    }
}
