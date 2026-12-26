package xyz.frentzel.caret.ssh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.frentzel.caret.testing.SampleData

class KeyChangesTest {
    private fun between(now: String, new: String) = KeyChanges.between(CurrentKeys(now), AuthorizedKeys.parse(new))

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
