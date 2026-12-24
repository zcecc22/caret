package xyz.frentzel.caret.ui.design

import org.junit.Assert.assertEquals
import org.junit.Test

class HostBadgeInitialsTest {
    @Test
    fun `initials come from the first two words or name parts`() {
        assertEquals("HS", initials("Home Server"))
        assertEquals("DE", initials("db-01.example"))
        assertEquals("RO", initials("router"))
        assertEquals("P", initials("p"))
        assertEquals("?", initials("   "))
        assertEquals("ÜB", initials("über box"))
    }

    @Test
    fun `an emoji is one character, never half of one`() {
        assertEquals("🚀", initials("🚀"))
        assertEquals("🚀🌕", initials("🚀 🌕"))
        assertEquals("A🚀", initials("a🚀"))
        assertEquals("RO", initials("🚀 Rocket"))
    }
}
