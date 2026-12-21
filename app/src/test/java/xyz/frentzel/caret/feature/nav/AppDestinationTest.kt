package xyz.frentzel.caret.feature.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure navigation logic behind the destination skeleton: [popNav] and [isNavAtRoot]. */
class AppDestinationTest {

    // --- popNav --------------------------------------------------------------------------

    @Test
    fun `popNav pops a pushed screen before touching the destination`() {
        val result = popNav(AppDestination.SETTINGS, listOf("license"))
        assertEquals(AppDestination.SETTINGS to emptyList<String>(), result)
    }

    @Test
    fun `popNav pops the deepest of several pushed screens`() {
        val result = popNav(AppDestination.HOSTS, listOf("scripts", "addEditScript"))
        assertEquals(AppDestination.HOSTS to listOf("scripts"), result)
    }

    @Test
    fun `popNav falls back to Hosts once subStack is empty`() {
        val result = popNav(AppDestination.SESSIONS, emptyList())
        assertEquals(AppDestination.HOSTS to emptyList<String>(), result)
    }

    @Test
    fun `popNav returns null at the true root`() {
        assertNull(popNav(AppDestination.HOSTS, emptyList()))
    }

    @Test
    fun `popNav from Sessions reaches Hosts in one step`() {
        // Mirrors the documented defect fix: back from a session (however it was opened) must land
        // on Home/Hosts specifically, not exit or land elsewhere.
        val afterOneBack = popNav(AppDestination.SESSIONS, emptyList())
        assertEquals(AppDestination.HOSTS, afterOneBack?.first)
        assertTrue(afterOneBack!!.second.isEmpty())
    }

    // --- isNavAtRoot -----------------------------------------------------------------------

    @Test
    fun `isNavAtRoot is true only at Hosts with nothing pushed`() {
        assertTrue(isNavAtRoot(AppDestination.HOSTS, emptyList()))
        assertFalse(isNavAtRoot(AppDestination.HOSTS, listOf("addEdit")))
        assertFalse(isNavAtRoot(AppDestination.SESSIONS, emptyList()))
        assertFalse(isNavAtRoot(AppDestination.KEYS, emptyList()))
        assertFalse(isNavAtRoot(AppDestination.SETTINGS, emptyList()))
    }
}
