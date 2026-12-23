package xyz.frentzel.caret.feature.home

import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Covers [buildSections] and the group colour helper behind the grouped server list. */
class HostGroupsTest {

    private fun host(
        id: Long,
        groupId: Long? = null,
        lastConnectedAt: Long? = null,
    ) =
        HostEntity(
            id = id,
            label = "h$id",
            hostname = "10.0.0.$id",
            port = 22,
            username = "alice",
            credentialId = 1L,
            lastConnectedAt = lastConnectedAt,
            createdAt = 0L,
            groupId = groupId,
        )

    private fun group(id: Long, color: Int = 0) =
        GroupEntity(id = id, name = "g$id", color = color)

    private fun ids(section: HostSection) = section.hosts.map { it.id }

    @Test
    fun `ungrouped block comes last`() {
        val sections = buildSections(listOf(host(1, groupId = 10), host(2)), listOf(group(10)))
        assertEquals(10L, sections[0].group?.id)
        assertNull(sections[1].group)
        assertEquals(listOf(2L), ids(sections[1]))
    }

    @Test
    fun `ungrouped block is omitted when empty`() {
        val sections = buildSections(listOf(host(1, groupId = 10)), listOf(group(10)))
        assertEquals(listOf<Long?>(10L), sections.map { it.group?.id })
    }

    @Test
    fun `no groups gives the flat list`() {
        val sections = buildSections(listOf(host(1), host(2)), emptyList())
        assertEquals(1, sections.size)
        assertEquals(listOf(1L, 2L), ids(sections[0]))
    }

    @Test
    fun `dangling groupId falls into the ungrouped block`() {
        val sections = buildSections(listOf(host(1, groupId = 99)), listOf(group(10)))
        assertNull(sections[1].group)
        assertEquals(listOf(1L), ids(sections[1]))
    }

    @Test
    fun `empty groups still get a section`() {
        val sections = buildSections(emptyList(), listOf(group(10), group(11)))
        assertEquals(listOf<Long?>(10L, 11L), sections.map { it.group?.id })
        assertEquals(true, sections.all { it.hosts.isEmpty() })
    }

    @Test
    fun `servers are alphabetical by the name the tile shows, ignoring case`() {
        val hosts = listOf(
            host(1).copy(label = "zeta"),
            host(2).copy(label = null, hostname = "Beta.example.com"),
            host(3).copy(label = "alpha"),
        )
        assertEquals(listOf(3L, 2L, 1L), ids(buildSections(hosts, emptyList())[0]))
    }

    @Test
    fun `groups are alphabetical, servers alphabetical inside each`() {
        val groups = listOf(group(10).copy(name = "work"), group(11).copy(name = "Home"))
        val hosts = listOf(host(1, groupId = 10).copy(label = "b"), host(2, groupId = 10).copy(label = "A"), host(3).copy(label = "c"))
        val sections = buildSections(hosts, groups)
        assertEquals(listOf<Long?>(11L, 10L, null), sections.map { it.group?.id })
        assertEquals(listOf(2L, 1L), ids(sections[1]))
    }

    @Test
    fun `nextGroupColor picks the first unused swatch`() {
        val s = GroupEntity.SWATCHES
        assertEquals(s[0], nextGroupColor(emptyList()))
        assertEquals(s[1], nextGroupColor(listOf(group(1, color = s[0]))))
        assertEquals(s[0], nextGroupColor(listOf(group(1, color = s[1]))))
    }

    @Test
    fun `nextGroupColor wraps when every swatch is taken`() {
        val s = GroupEntity.SWATCHES
        val all = s.mapIndexed { i, c -> group(i.toLong(), color = c) }
        assertEquals(s[0], nextGroupColor(all))
        assertEquals(s[1], nextGroupColor(all + group(99, color = s[0])))
    }
}
