package xyz.frentzel.caret.ui.design

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewLinesTest {
    @Test
    fun `the preview is the last lines with text, trimmed, ending at the cursor row`() {
        assertEquals(listOf("b", "c", "\$"), previewLines(listOf("a", "b", "c", "\$   ")))
        assertEquals(listOf("x", "", "y"), previewLines(listOf("x", "", "y", "", "   ")))
        assertEquals(emptyList<String>(), previewLines(listOf("", "   ")))
    }
}
