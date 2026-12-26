package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.testing.SampleData

class KeyChangesTest {
    private fun between(now: String, new: String) = KeyEdit(KeyAction.REPLACE, AuthorizedKeys.parse(new)).changesTo(now.toRaw())

    private fun edit(action: KeyAction, raw: String, key: String) = KeyEdit(action, AuthorizedKeys.parse(key)).applyTo(raw)

    // A comment in Latin-1, a line sshd ignores, Windows line ends and no last line end.
    private val messy = "# caf\u00e9\r\n\r\nssh-dss AAAA old\r\nrestrict ${SampleData.ED25519} r\u00e9mi\r\n${SampleData.ED25519}"

    @Test
    fun `adding a Key leaves every other byte alone`() {
        assertEquals("$messy\n${SampleData.ECDSA} new\n", edit(KeyAction.ADD, messy, "${SampleData.ECDSA} new"))
        assertEquals("${SampleData.ECDSA} é\n".toRaw(), edit(KeyAction.ADD, "", "${SampleData.ECDSA} é"))
        assertEquals("a\nno-pty ${SampleData.ECDSA}\n", edit(KeyAction.ADD, "a\n", "no-pty ${SampleData.ECDSA}"))
    }

    @Test
    fun `a Key that is there already isn't added again, and its limits are told`() {
        assertEquals(messy, edit(KeyAction.ADD, messy, "${SampleData.ED25519} other name"))
        val add = KeyEdit(KeyAction.ADD, AuthorizedKeys.parse(SampleData.ED25519))
        assertTrue(add.leavesLimits(messy))
        assertFalse(add.leavesLimits(SampleData.ED25519))
        assertTrue(add.changesTo(messy).none)
    }

    @Test
    fun `removing a Key takes all its lines, whatever their options, and nothing else`() {
        val key = "${SampleData.ED25519} any name"
        assertEquals("# caf\u00e9\r\n\r\nssh-dss AAAA old\r", edit(KeyAction.REMOVE, messy, key))
        assertEquals("${SampleData.ECDSA}\n", edit(KeyAction.REMOVE, "${SampleData.ED25519}\n${SampleData.ECDSA}\n", key))
        assertEquals(messy, edit(KeyAction.REMOVE, messy, SampleData.ECDSA))
        val change = KeyEdit(KeyAction.REMOVE, AuthorizedKeys.parse(key)).changesTo(messy)
        assertEquals(1 to 0, change.removed.size to change.unknownRemoved.size)
        // Mentioned in a comment is not there.
        assertEquals("#${SampleData.ED25519}", edit(KeyAction.REMOVE, "#${SampleData.ED25519}", key))
    }

    @Test
    fun `names, comments, order and blank lines are no change`() {
        assertTrue(between("# mine\r\n\r\n${SampleData.ED25519} a\r\n${SampleData.ECDSA} b", "${SampleData.ECDSA}\n${SampleData.ED25519} c\n").none)
    }

    @Test
    fun `a Key that goes is named as the server names it`() {
        val change = between("${SampleData.ED25519} backup job\n", SampleData.ECDSA)
        assertEquals("backup job", change.removed.single().comment)
        assertEquals(SampleData.ECDSA, change.added.single().key.line())
        assertEquals(1, change.removals)
    }

    @Test
    fun `other options are a change of the same Key`() {
        val change = between("restrict ${SampleData.ED25519}", SampleData.ED25519)
        assertFalse(change.none)
        assertEquals("restrict" to null, change.changed.single().let { (old, new) -> old.options to new.options })
        assertEquals(0, change.removals)
        val twice = between("restrict ${SampleData.ED25519}\n${SampleData.ED25519}", SampleData.ED25519)
        assertEquals("restrict", twice.changed.single().first.options)
    }

    @Test
    fun `a line Caret can't read goes too, and counts`() {
        val change = between("${SampleData.ED25519}\nssh-dss AAAA old\n\u00a0${SampleData.ECDSA}", SampleData.ED25519)
        assertEquals(listOf("ssh-dss AAAA old", "\u00a0${SampleData.ECDSA}"), change.unknownRemoved)
        assertFalse(change.none)
    }
}
