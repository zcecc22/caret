package xyz.frentzel.caret.feature.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStackTest {
    @Test
    fun `back pops the top screen, and returns null at Home`() {
        assertEquals(listOf("settings"), popNav(listOf("settings", "license")))
        assertEquals(emptyList<String>(), popNav(listOf("terminal")))
        assertNull(popNav(emptyList()))
    }

    @Test
    fun `only an empty stack is the root`() {
        assertTrue(isNavAtRoot(emptyList()))
        assertFalse(isNavAtRoot(listOf("keys")))
    }

    @Test
    fun `pushing the screen already on top changes nothing`() {
        assertEquals(listOf("terminal"), pushNav(listOf("terminal"), "terminal"))
        assertEquals(listOf("settings", "license"), pushNav(listOf("settings"), "license"))
        assertEquals(listOf("terminal", "settings", "terminal"), pushNav(listOf("terminal", "settings"), "terminal"))
    }
}
