package xyz.frentzel.caret.feature.home

import xyz.frentzel.caret.core.db.entities.GroupEntity
import xyz.frentzel.caret.core.db.entities.HostEntity

/** One block of the list: [group] null is the ungrouped block, which always renders last. */
data class HostSection(val group: GroupEntity?, val hosts: List<HostEntity>)

/**
 * Groups by name, servers inside each by the name their tile shows (the label, else the hostname),
 * both ignoring case; servers without a group come last.
 */
fun buildSections(
    hosts: List<HostEntity>,
    groups: List<GroupEntity>,
): List<HostSection> {
    val known = groups.mapTo(HashSet()) { it.id }
    val byGroup = hosts.groupBy { host -> host.groupId?.takeIf { id -> id in known } }
    fun ordered(section: List<HostEntity>) =
        section.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label ?: it.hostname })
    val ungrouped = byGroup[null].orEmpty()
    return buildList {
        groups.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .forEach { add(HostSection(it, ordered(byGroup[it.id].orEmpty()))) }
        if (ungrouped.isNotEmpty()) add(HostSection(null, ordered(ungrouped)))
    }
}

fun nextGroupColor(existing: List<GroupEntity>): Int {
    val used = existing.mapTo(HashSet()) { it.color }
    return GroupEntity.SWATCHES.firstOrNull { it !in used }
        ?: GroupEntity.SWATCHES[existing.size % GroupEntity.SWATCHES.size]
}
