package xyz.frentzel.caret.terminal

/**
 * Drops inline-image escape sequences from shell output before it reaches the Termux engine:
 * iTerm2's `OSC 1337 ; … ST` and Sixel's `DCS <params> q … ST`.
 *
 * The engine parses both. For an image it buffers the whole base64 or sixel argument (up to
 * `TerminalBitmap.MAX_BITMAP_SIZE`, 100 MB or more) and decodes it with BitmapFactory, all on the
 * main thread inside `TerminalEmulator.append`. Caret never draws images, so a server sending one
 * would only stall the UI or get the process killed for memory, taking every session with it.
 *
 * Everything else passes through byte for byte. The filter tracks the strings the engine treats
 * as data (OSC, DCS, APC) so an introducer inside one of them is left alone, as the engine leaves
 * it, and it ends a string where the engine does: OSC on BEL or `ESC \`, DCS and APC on `ESC \`, any
 * of them on CAN or SUB. An image sequence costs no memory while it is dropped, however long it is;
 * only the few bytes of a possible introducer are held back between reads. Only 7-bit introducers
 * matter: the engine ignores C1 controls, and the bytes involved are ASCII, so never part of a
 * multi-byte UTF-8 character.
 *
 * Not thread-safe: one instance per connection, fed by its reader loop.
 */
class ImageSequenceFilter {
    private enum class State {
        NORMAL, ESC,
        OSC_PREFIX, DCS_PREFIX,
        PASS_OSC, PASS_OSC_ESC, PASS_DCS, PASS_DCS_ESC, PASS_APC, PASS_APC_ESC,
        DROP_OSC, DROP_OSC_ESC, DROP_DCS, DROP_DCS_ESC,
    }

    private var state = State.NORMAL

    // An introducer seen but not yet decided: "ESC ]" plus up to "1337;", or "ESC P" plus params.
    private val pending = ByteArray(MAX_PENDING)
    private var pendingLength = 0

    /** The most bytes [filter] can write for [length] input bytes: what is held back, plus the input. */
    fun maxOutput(length: Int): Int = length + MAX_PENDING

    /** Filters `src[0 until length]` into [dst], which needs [maxOutput] room. Returns the bytes written. */
    fun filter(src: ByteArray, length: Int, dst: ByteArray): Int {
        var out = 0
        fun emit(b: Byte) {
            dst[out++] = b
        }
        fun flushPending() {
            System.arraycopy(pending, 0, dst, out, pendingLength)
            out += pendingLength
            pendingLength = 0
        }
        fun hold(b: Byte) {
            pending[pendingLength++] = b
        }

        for (i in 0 until length) {
            val b = src[i]
            val c = b.toInt() and 0xFF
            var redo = true
            while (redo) {
                redo = false
                when (state) {
                    State.NORMAL ->
                        if (c == ESC_BYTE) {
                            hold(b)
                            state = State.ESC
                        } else {
                            emit(b)
                        }

                    State.ESC -> when (c) {
                        ']'.code -> { hold(b); state = State.OSC_PREFIX }
                        'P'.code -> { hold(b); state = State.DCS_PREFIX }
                        '_'.code -> { flushPending(); emit(b); state = State.PASS_APC }
                        else -> {
                            // Not a string introducer: the ESC and this byte are the engine's to read.
                            // Re-read this byte as normal text, since it may be another ESC.
                            flushPending()
                            state = State.NORMAL
                            redo = true
                        }
                    }

                    State.OSC_PREFIX -> {
                        // pending is "ESC ]" + a prefix of "1337;".
                        val index = pendingLength - 2
                        if (index < OSC_IMAGE.length && c == OSC_IMAGE[index].code) {
                            hold(b)
                            if (index + 1 == OSC_IMAGE.length) {
                                pendingLength = 0
                                state = State.DROP_OSC
                            }
                        } else {
                            // Some other OSC: pass the introducer, then follow the string.
                            flushPending()
                            state = State.PASS_OSC
                            redo = true
                        }
                    }

                    State.DCS_PREFIX ->
                        if ((c in '0'.code..'9'.code || c == ';'.code) && pendingLength < MAX_PENDING) {
                            hold(b)
                        } else if (c == 'q'.code && pendingLength < MAX_PENDING) {
                            pendingLength = 0
                            state = State.DROP_DCS
                        } else {
                            flushPending()
                            state = State.PASS_DCS
                            redo = true
                        }

                    State.PASS_OSC -> {
                        emit(b)
                        state = when (c) {
                            BEL, CAN, SUB -> State.NORMAL
                            ESC_BYTE -> State.PASS_OSC_ESC
                            else -> State.PASS_OSC
                        }
                    }
                    State.PASS_OSC_ESC -> {
                        // The engine keeps a lone ESC inside an OSC as data; only "ESC \" ends it.
                        emit(b)
                        state = when (c) {
                            '\\'.code, CAN, SUB -> State.NORMAL
                            ESC_BYTE -> State.PASS_OSC_ESC
                            BEL -> State.NORMAL
                            else -> State.PASS_OSC
                        }
                    }

                    State.PASS_DCS, State.PASS_APC -> {
                        emit(b)
                        val inDcs = state == State.PASS_DCS
                        state = when (c) {
                            CAN, SUB -> State.NORMAL
                            ESC_BYTE -> if (inDcs) State.PASS_DCS_ESC else State.PASS_APC_ESC
                            else -> state
                        }
                    }
                    State.PASS_DCS_ESC, State.PASS_APC_ESC -> {
                        emit(b)
                        val inDcs = state == State.PASS_DCS_ESC
                        state = when (c) {
                            '\\'.code, CAN, SUB -> State.NORMAL
                            ESC_BYTE -> state
                            else -> if (inDcs) State.PASS_DCS else State.PASS_APC
                        }
                    }

                    State.DROP_OSC -> state = when (c) {
                        BEL, CAN, SUB -> State.NORMAL
                        ESC_BYTE -> State.DROP_OSC_ESC
                        else -> State.DROP_OSC
                    }
                    State.DROP_OSC_ESC -> state = when (c) {
                        '\\'.code, BEL, CAN, SUB -> State.NORMAL
                        ESC_BYTE -> State.DROP_OSC_ESC
                        else -> State.DROP_OSC
                    }

                    State.DROP_DCS -> state = when (c) {
                        CAN, SUB -> State.NORMAL
                        ESC_BYTE -> State.DROP_DCS_ESC
                        else -> State.DROP_DCS
                    }
                    State.DROP_DCS_ESC -> state = when (c) {
                        '\\'.code, CAN, SUB -> State.NORMAL
                        ESC_BYTE -> State.DROP_DCS_ESC
                        else -> State.DROP_DCS
                    }
                }
            }
        }
        return out
    }

    private companion object {
        const val ESC_BYTE = 0x1B
        const val BEL = 0x07
        const val CAN = 0x18
        const val SUB = 0x1A

        /** What follows "ESC ]" for an iTerm2 image. */
        const val OSC_IMAGE = "1337;"

        /** "ESC P" and up to this many parameter bytes before deciding; longer is not Sixel's shape. */
        const val MAX_PENDING = 32
    }
}
