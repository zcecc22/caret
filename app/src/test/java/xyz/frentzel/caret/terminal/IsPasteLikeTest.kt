package xyz.frentzel.caret.terminal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IsPasteLikeTest {
    @Test
    fun `typing, gesture words, autocorrect and Enter are not pastes`() {
        listOf("a", "\n", "hello", "über", "\ud83d\ude00", "word\n", "word\r", "ls -la", "\t").forEach {
            assertFalse("\"$it\"", isPasteLike(it))
        }
    }

    @Test
    fun `several lines are a paste, wherever the breaks are`() {
        listOf("rm -rf x\nls", "a\nb\n", "a\r\nb", "\n\n", "line\r\n", "\nls").forEach {
            assertTrue("\"$it\"", isPasteLike(it))
        }
    }

    @Test
    fun `any ESC or C1 control makes it a paste, even on one line`() {
        listOf("\u001b[201~echo", "a\u001bb", "x\u009b31m", "\u0085").forEach {
            assertTrue("\"$it\"", isPasteLike(it))
        }
    }
}
