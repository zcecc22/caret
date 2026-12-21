package xyz.frentzel.caret.feature.host

import xyz.frentzel.caret.core.db.entities.HostEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HostDuplicationTest {

    private val original = HostEntity(
        id = 1L,
        label = "original",
        hostname = "10.0.0.1",
        port = 22,
        username = "user",
        credentialId = 1L,
        lastConnectedAt = 123L,
        connectCount = 5,
        position = 3,
        createdAt = 0L,
        proxyJumpHostId = 4L,
        groupId = 2L,
    )

    @Test
    fun `the copy is a new row with fresh usage history`() {
        val copy = duplicatedHost(original, now = 999L)
        assertEquals(0L, copy.id)
        assertEquals("original (copy)", copy.label)
        assertNull(copy.lastConnectedAt)
        assertEquals(0, copy.connectCount)
        assertNull(copy.position)
        assertEquals(999L, copy.createdAt)
    }

    @Test
    fun `the copy keeps the connection settings`() {
        val copy = duplicatedHost(original, now = 999L)
        assertEquals(original.hostname, copy.hostname)
        assertEquals(original.port, copy.port)
        assertEquals(original.username, copy.username)
        assertEquals(original.credentialId, copy.credentialId)
        assertEquals(original.proxyJumpHostId, copy.proxyJumpHostId)
        assertEquals(original.groupId, copy.groupId)
    }

    @Test
    fun `an unlabelled host is named after its hostname`() {
        assertEquals("10.0.0.1 (copy)", duplicatedHost(original.copy(label = null), now = 0L).label)
    }
}
