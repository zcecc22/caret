package xyz.frentzel.caret.terminal

import java.io.ByteArrayOutputStream

/**
 * Drops inline images from shell output before it reaches the Termux engine: iTerm2's
 * `OSC 1337 ; … ST` and Sixel's `DCS <params> q … ST`.
 *
 * The engine parses both. For an image it buffers the whole base64 or sixel argument (up to
 * `TerminalBitmap.MAX_BITMAP_SIZE`, 100 MB or more) and decodes it with BitmapFactory, all on the
 * main thread inside `TerminalEmulator.append`. Caret never draws images, so a server sending one
 * would only stall the UI or get the process killed for memory, taking every session with it.
 *
 * It doesn't follow the engine's own rules for where a string ends, which are full of exceptions a
 * hostile server could use to slip an image past. An OSC or DCS is held back until its end and then
 * passed whole, and only if it leaves nothing to interpret: no ESC inside, and no longer than the
 * engine takes. One that is too long the engine would give up on midway, printing the rest of a
 * large Clipboard copy (OSC 52) on the screen; here all of it is dropped. An APC, which the engine
 * ignores, is dropped too. Other control characters inside a string are left out: a Clipboard copy
 * broken into lines arrives as one.
 *
 * All else passes through byte for byte. Only 7-bit introducers matter: the engine ignores C1
 * controls, and the bytes involved are ASCII, so never part of a multi-byte UTF-8 character.
 *
 * Not thread-safe: one instance per connection, fed by its reader loop.
 */
class ImageSequenceFilter {
    private enum class State {
        NORMAL, ESC,

        /** Holding a string back. */
        COLLECT,

        /** Inside an image, however long it is, until its end. */
        DROP_IMAGE,

        /** Inside a string too long to pass. A line break ends it too: its end may never come. */
        DROP_OVERLONG,
    }

    private var state = State.NORMAL

    /** What introduced the string: `]`, `P` or `_`. */
    private var kind = 0

    /** An ESC inside a string: its end, if a backslash follows. */
    private var escaped = false

    /** The string so far, without its introducer. */
    private val held = ByteArrayOutputStream()
    private var heldEsc = false

    /** Still only what can stand before a type's `;` (OSC) or Sixel's `q` (DCS). */
    private var inParameters = false

    // The type as the engine computes it, overflow included, or 2^32 + 1337 would be an image to it alone.
    private var oscType = 0

    /** The most bytes [filter] can write for [length] input bytes: what is held back, plus the input. */
    fun maxOutput(length: Int): Int = length + MAX_CLIPBOARD + 4

    /** Filters `src[0 until length]` into [dst], which needs [maxOutput] room. Returns the bytes written. */
    fun filter(src: ByteArray, length: Int, dst: ByteArray): Int {
        var out = 0
        for (i in 0 until length) {
            val c = src[i].toInt() and 0xFF
            when (state) {
                State.NORMAL -> if (c == ESC) state = State.ESC else dst[out++] = src[i]

                State.ESC -> when {
                    c == ']'.code || c == 'P'.code || c == '_'.code -> begin(c)
                    c == CAN || c == SUB -> state = State.NORMAL
                    // Obeyed at once, and the sequence goes on.
                    c < 0x20 && c != ESC -> dst[out++] = src[i]
                    else -> {
                        dst[out++] = ESC.toByte()
                        if (c != ESC) {
                            dst[out++] = src[i]
                            state = State.NORMAL
                        }
                    }
                }

                State.COLLECT -> when {
                    endsString(c) -> {
                        if (kind != '_'.code && !heldEsc) {
                            dst[out++] = ESC.toByte()
                            dst[out++] = kind.toByte()
                            held.toByteArray().let { it.copyInto(dst, out); out += it.size }
                            // The terminator it came with: the engine answers a colour query in kind.
                            if (c == BEL) dst[out++] = BEL.toByte() else { dst[out++] = ESC.toByte(); dst[out++] = '\\'.code.toByte() }
                        }
                        end()
                    }
                    c == CAN || c == SUB -> end()
                    c == ESC -> escaped = true
                    else -> {
                        if (escaped) heldEsc = true
                        escaped = false
                        if (c >= 0x20) collect(src[i], c)
                    }
                }

                State.DROP_IMAGE, State.DROP_OVERLONG -> when {
                    endsString(c) || c == CAN || c == SUB -> end()
                    state == State.DROP_OVERLONG && (c == '\n'.code || c == '\r'.code) -> {
                        end()
                        dst[out++] = src[i]
                    }
                    else -> escaped = c == ESC
                }
            }
        }
        return out
    }

    private fun begin(introducer: Int) {
        state = State.COLLECT
        kind = introducer
        inParameters = true
        oscType = 0
    }

    private fun end() {
        state = State.NORMAL
        held.reset()
        escaped = false
        heldEsc = false
    }

    private fun endsString(c: Int) = (escaped && c == '\\'.code) || (c == BEL && kind == ']'.code)

    private fun collect(byte: Byte, c: Int) {
        if (inParameters) {
            val digit = c in '0'.code..'9'.code
            val image = when (kind) {
                ']'.code -> c == ';'.code && oscType == IMAGE_OSC
                'P'.code -> c == 'q'.code
                else -> false
            }
            if (image) {
                held.reset()
                state = State.DROP_IMAGE
                return
            }
            if (digit) oscType = oscType * 10 + (c - '0'.code)
            inParameters = digit || (kind == 'P'.code && c == ';'.code)
        }
        held.write(byte.toInt())
        if (held.size() > MAX_STRING && (held.size() > MAX_CLIPBOARD || !isClipboard())) {
            held.reset()
            state = State.DROP_OVERLONG
        }
    }

    private fun isClipboard() = kind == ']'.code && oscType == CLIPBOARD_OSC

    private companion object {
        const val ESC = 0x1B
        const val BEL = 0x07
        const val CAN = 0x18
        const val SUB = 0x1A

        const val CLIPBOARD_OSC = 52
        const val IMAGE_OSC = 1337

        // Under what the engine collects: 16,384 characters, and 102,410 for OSC 52.
        const val MAX_STRING = 16_000
        const val MAX_CLIPBOARD = 102_000
    }
}
