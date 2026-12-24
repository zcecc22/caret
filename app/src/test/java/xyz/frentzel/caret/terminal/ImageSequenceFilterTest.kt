package xyz.frentzel.caret.terminal

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSequenceFilterTest {
    private val esc = "\u001b"
    private val st = "$esc\\"
    private val bel = "\u0007"

    /** Runs [input] through one filter in [chunks], as a reader loop would. */
    private fun filtered(input: ByteArray, chunks: List<IntRange>): ByteArray {
        val filter = ImageSequenceFilter()
        val out = ByteArrayOutputStream()
        for (range in chunks) {
            val src = input.copyOfRange(range.first, range.last + 1)
            val dst = ByteArray(filter.maxOutput(src.size))
            val n = filter.filter(src, src.size, dst)
            assertTrue("wrote past maxOutput", n <= dst.size)
            out.write(dst, 0, n)
        }
        return out.toByteArray()
    }

    /** Checks [input] filters to [expected] read whole, a byte at a time, and split at every point. */
    private fun assertFilters(input: String, expected: String) {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val want = expected.toByteArray(Charsets.UTF_8)
        fun check(label: String, chunks: List<IntRange>) =
            assertEquals(label, String(want, Charsets.UTF_8), String(filtered(bytes, chunks), Charsets.UTF_8))
        check("whole", listOf(bytes.indices))
        check("byte by byte", bytes.indices.map { it..it })
        for (split in 1 until bytes.size) check("split at $split", listOf(0 until split, split until bytes.size))
    }

    @Test
    fun `plain text, UTF-8 and ordinary sequences pass through unchanged`() {
        val text = "plain \u00e9\u4e2d\ud83d\ude00 $esc[31mred$esc[0m $esc(0x$esc(B ${esc}7$esc" + "8 $esc$esc[2J end"
        assertFilters(text, text)
    }

    @Test
    fun `an iTerm2 inline image is dropped, whichever terminator ends it`() {
        val image = "1337;File=inline=1;size=4:QUJDRA=="
        assertFilters("before $esc]$image$bel after", "before  after")
        assertFilters("before $esc]$image$st after", "before  after")
    }

    @Test
    fun `a Sixel image is dropped, and other DCS strings are not`() {
        assertFilters("a${esc}P0;1;0q\"1;1;2;2#0;2;0;0;0#0!2~-$st" + "b", "ab")
        assertFilters("a${esc}Pq#0;2;100;0;0#0~~$st" + "b", "ab")
        val decrqss = "${esc}P\$qm$st"
        val xtgettcap = "${esc}P+q544e$st"
        assertFilters("a${decrqss}b${xtgettcap}c", "a${decrqss}b${xtgettcap}c")
    }

    @Test
    fun `other OSC strings pass, including clipboard, title and links`() {
        val osc52 = "$esc]52;c;aGVsbG8=$bel"
        val title = "$esc]2;my title$st"
        val link = "$esc]8;;https://example.com$st" + "link$esc]8;;$st"
        val numberStartingWith1337 = "$esc]13370;x$bel"
        assertFilters("$osc52$title$link$numberStartingWith1337", "$osc52$title$link$numberStartingWith1337")
    }

    @Test
    fun `a string with another sequence inside is dropped whole, and an APC always`() {
        assertFilters("$esc]2;a$esc]1337;b${st}x", "x")
        assertFilters("${esc}_G$esc]1337;x${st}y", "y")
    }

    @Test
    fun `a Clipboard copy broken into lines arrives as one`() =
        assertFilters("$esc]52;c;aGVs\r\nbG8=$bel", "$esc]52;c;aGVsbG8=$bel")

    @Test
    fun `an image is dropped however its introducer is written`() {
        assertFilters("a$esc]01337;x${bel}b", "ab")
        assertFilters("a$esc]4294968633;x${bel}b", "ab")
        assertFilters("a${esc}P${"0".repeat(40)}q#0$st" + "b", "ab")
    }

    @Test
    fun `CAN or SUB abort a dropped image, as they abort any string`() {
        assertFilters("$esc]1337;File=inline=1:AAAA\u0018after", "after")
        assertFilters("${esc}Pq#0~~\u001aafter", "after")
    }

    @Test
    fun `an unterminated image holds back nothing, however long it runs`() {
        val filter = ImageSequenceFilter()
        val start = "$esc]1337;File=inline=1:".toByteArray()
        val dst = ByteArray(filter.maxOutput(8192))
        assertEquals(0, filter.filter(start, start.size, dst))
        val chunk = ByteArray(8192) { 'A'.code.toByte() }
        repeat(1024) { assertEquals(0, filter.filter(chunk, chunk.size, dst)) } // 8 MB of base64
        val end = "${bel}visible".toByteArray()
        val n = filter.filter(end, end.size, dst)
        assertEquals("visible", String(dst, 0, n))
    }
}
