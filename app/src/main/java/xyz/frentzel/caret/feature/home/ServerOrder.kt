package xyz.frentzel.caret.feature.home

import xyz.frentzel.caret.core.db.entities.HostEntity

/** By the name a server's tile shows (the label, else the hostname), ignoring case. */
fun List<HostEntity>.alphabetical(): List<HostEntity> =
    sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label ?: it.hostname })
