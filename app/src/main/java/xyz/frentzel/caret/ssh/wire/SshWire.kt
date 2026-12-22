package xyz.frentzel.caret.ssh.wire

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.math.BigInteger

/** Malformed or truncated SSH wire data. */
class SshWireException(message: String) : IOException(message)

/** RFC 4251 section 5 encoding: what key blobs, signatures, certificates and agent messages are made of. */
class SshWireWriter {
    private val out = ByteArrayOutputStream()

    val size: Int get() = out.size()

    fun raw(bytes: ByteArray) = apply { out.write(bytes) }

    fun byte(value: Int) = apply { out.write(value and 0xFF) }

    fun bool(value: Boolean) = byte(if (value) 1 else 0)

    fun uint32(value: Int) = apply {
        for (shift in intArrayOf(24, 16, 8, 0)) out.write(value ushr shift and 0xFF)
    }

    fun uint32(value: Long) = uint32(value.toInt())

    fun uint64(value: Long) = apply {
        for (shift in 56 downTo 0 step 8) out.write((value ushr shift).toInt() and 0xFF)
    }

    fun string(bytes: ByteArray) = apply {
        uint32(bytes.size)
        out.write(bytes)
    }

    fun string(text: String) = string(text.toByteArray(Charsets.UTF_8))

    /** Two's complement, minimal, and zero as the empty string. */
    fun mpint(value: BigInteger) = string(if (value.signum() == 0) ByteArray(0) else value.toByteArray())

    fun nameList(names: List<String>) = string(names.joinToString(","))

    fun bytes(): ByteArray = out.toByteArray()
}

/** Reads what [SshWireWriter] writes; every read past the end throws [SshWireException]. */
class SshWireReader(private val data: ByteArray, private var position: Int = 0) {
    val remaining: Int get() = data.size - position

    val hasMore: Boolean get() = remaining > 0

    private fun need(count: Int) {
        if (count < 0 || count > remaining) throw SshWireException("truncated: need $count bytes, $remaining left")
    }

    fun byte(): Int {
        need(1)
        return data[position++].toInt() and 0xFF
    }

    fun bool(): Boolean = byte() != 0

    fun uint32(): Long {
        need(4)
        var value = 0L
        repeat(4) { value = value shl 8 or (data[position++].toLong() and 0xFF) }
        return value
    }

    fun uint64(): Long {
        need(8)
        var value = 0L
        repeat(8) { value = value shl 8 or (data[position++].toLong() and 0xFF) }
        return value
    }

    fun raw(count: Int): ByteArray {
        need(count)
        return data.copyOfRange(position, position + count).also { position += count }
    }

    fun string(): ByteArray {
        val length = uint32()
        if (length > remaining) throw SshWireException("string of $length bytes, $remaining left")
        return raw(length.toInt())
    }

    fun utf8(): String = string().toString(Charsets.UTF_8)

    fun mpint(): BigInteger = string().let { if (it.isEmpty()) BigInteger.ZERO else BigInteger(it) }

    fun nameList(): List<String> = utf8().let { if (it.isEmpty()) emptyList() else it.split(',') }

    fun rest(): ByteArray = raw(remaining)

    /** For a blob that must hold exactly one value: trailing bytes mean it isn't what it claims. */
    fun requireEnd() {
        if (hasMore) throw SshWireException("$remaining unexpected trailing bytes")
    }
}
