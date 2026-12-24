package xyz.frentzel.caret.feature.home

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.frentzel.caret.testing.SampleData

class ServerOrderTest {
    @Test
    fun `servers are alphabetical by the name the tile shows, ignoring case`() {
        val hosts = listOf(
            SampleData.host(1, "zeta", "a.example.com", "u"),
            SampleData.host(2, null, "Beta.example.com", "u"),
            SampleData.host(3, "alpha", "z.example.com", "u"),
        )
        assertEquals(listOf(3L, 2L, 1L), hosts.alphabetical().map { it.id })
    }
}
