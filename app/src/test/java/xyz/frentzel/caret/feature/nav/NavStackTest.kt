package xyz.frentzel.caret.feature.nav

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavStackTest {
    @Test
    fun `back pops the top screen, and returns null at Home`() {
        assertEquals(listOf(Screen.Settings), popNav(listOf(Screen.Settings, Screen.Keys)))
        assertEquals(emptyList<Screen>(), popNav(listOf(Screen.Terminal)))
        assertNull(popNav(emptyList()))
    }

    @Test
    fun `only an empty stack is the root`() {
        assertTrue(isNavAtRoot(emptyList()))
        assertFalse(isNavAtRoot(listOf(Screen.Keys)))
    }

    @Test
    fun `pushing the screen already on top changes nothing`() {
        assertEquals(listOf(Screen.Terminal), pushNav(listOf(Screen.Terminal), Screen.Terminal))
        assertEquals(listOf(Screen.EditServer(1), Screen.EditServer(2)), pushNav(listOf(Screen.EditServer(1)), Screen.EditServer(2)))
        assertEquals(
            listOf(Screen.Terminal, Screen.Settings, Screen.Terminal),
            pushNav(listOf(Screen.Terminal, Screen.Settings), Screen.Terminal),
        )
    }

    /** Android writes the stack out when it ends the process, and reads back copies. */
    @Test
    fun `a stack read back from saved state is the same stack`() {
        val stack = ArrayList(listOf(Screen.Home, Screen.EditServer(7), Screen.EditServer(null), Screen.Terminal, Screen.Keys, Screen.Settings))
        val bytes = ByteArrayOutputStream().also { ObjectOutputStream(it).writeObject(stack) }.toByteArray()
        assertEquals(stack, ObjectInputStream(ByteArrayInputStream(bytes)).readObject())
    }
}
