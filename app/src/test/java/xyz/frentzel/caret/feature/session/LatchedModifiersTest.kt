package xyz.frentzel.caret.feature.session

import org.junit.Assert.assertEquals
import org.junit.Test

class LatchedModifiersTest {
    @Test
    fun `ctrl maps letters case-insensitively`() {
        assertEquals("\u0003", applyLatchedModifiers("c", ctrl = true, alt = false))
        assertEquals("\u0003", applyLatchedModifiers("C", ctrl = true, alt = false))
    }

    @Test
    fun `ctrl maps the punctuation a hardware Ctrl does`() {
        assertEquals("\u001B", applyLatchedModifiers("[", ctrl = true, alt = false))
        assertEquals("\u0000", applyLatchedModifiers(" ", ctrl = true, alt = false))
        assertEquals("\u001C", applyLatchedModifiers("\\", ctrl = true, alt = false))
        assertEquals("\u001F", applyLatchedModifiers("/", ctrl = true, alt = false))
    }

    @Test
    fun `ctrl on a character with no control code sends it unchanged`() {
        assertEquals("é", applyLatchedModifiers("é", ctrl = true, alt = false))
    }

    @Test
    fun `alt prefixes escape`() {
        assertEquals("\u001Bb", applyLatchedModifiers("b", ctrl = false, alt = true))
    }

    @Test
    fun `ctrl and alt latched together both apply to the same key`() {
        assertEquals("\u001B\u0018", applyLatchedModifiers("x", ctrl = true, alt = true))
    }

    @Test
    fun `only the first code point of a burst is modified`() {
        assertEquals("\u0003at", applyLatchedModifiers("cat", ctrl = true, alt = false))
        assertEquals("\u001B😀x", applyLatchedModifiers("😀x", ctrl = false, alt = true))
    }
}
