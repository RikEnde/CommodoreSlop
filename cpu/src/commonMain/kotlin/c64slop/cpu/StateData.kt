// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.cpu

/**
 * Builds a save state: numbers big-endian, byte arrays and strings preceded
 * by their length. A [StateReader] reads the values back in the same order;
 * nothing in the bytes says what they are, so the format's version says that.
 */
class StateWriter {
    private var data = ByteArray(1 shl 16)
    private var size = 0

    fun byte(value: Int) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = value.toByte()
    }

    fun boolean(value: Boolean) = byte(if (value) 1 else 0)

    fun int(value: Int) {
        for (shift in 24 downTo 0 step 8) byte(value ushr shift)
    }

    fun long(value: Long) {
        int((value ushr 32).toInt())
        int(value.toInt())
    }

    fun bytes(value: ByteArray, from: Int = 0, to: Int = value.size) {
        int(to - from)
        if (size + (to - from) > data.size) data = data.copyOf(maxOf(data.size * 2, size + (to - from)))
        value.copyInto(data, size, from, to)
        size += to - from
    }

    fun ints(value: IntArray) {
        int(value.size)
        for (v in value) int(v)
    }

    fun string(value: String) = bytes(value.encodeToByteArray())

    fun toByteArray(): ByteArray = data.copyOf(size)
}

/**
 * Reads what a [StateWriter] wrote.
 * @throws IllegalArgumentException from any read past the end.
 */
class StateReader(private val data: ByteArray) {
    private var position = 0

    val atEnd: Boolean get() = position == data.size

    fun byte(): Int {
        require(position < data.size) { "The save state is cut short" }
        return data[position++].toInt() and 0xFF
    }

    fun boolean(): Boolean = byte() != 0

    fun int(): Int {
        var value = 0
        repeat(4) { value = (value shl 8) or byte() }
        return value
    }

    fun long(): Long = (int().toLong() shl 32) or (int().toLong() and 0xFFFFFFFFL)

    fun bytes(): ByteArray {
        val length = int()
        require(length >= 0 && length <= data.size - position) { "The save state is cut short" }
        return data.copyOfRange(position, position + length).also { position += length }
    }

    fun ints(): IntArray {
        val length = int()
        require(length >= 0 && length <= (data.size - position) / 4) { "The save state is cut short" }
        return IntArray(length) { int() }
    }

    fun string(): String = bytes().decodeToString()

    /** An int that must be in [range]; a value outside it means the state is damaged. */
    fun int(range: IntRange): Int = int().also { require(it in range) { "The save state is damaged" } }
}
