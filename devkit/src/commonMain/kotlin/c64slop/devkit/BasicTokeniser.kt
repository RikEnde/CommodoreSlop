// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

/**
 * Turns BASIC V2 source text into a tokenised program, byte for byte what the
 * C64's BASIC stores from `$0801` when the same lines are typed in, ready to
 * save to disk, `LOAD` and `RUN`.
 *
 * Lines may start with a line number. A line without one is numbered 10 more
 * than the line before (the first is 10), so a program that never uses GOTO
 * needs none. Numbers must go up. Blank lines are skipped. As when typing,
 * spaces after the line number and at the end of a line are dropped.
 *
 * The rules that decide what becomes a token are BASIC's own: it tries its
 * keywords in its table's order at every character outside strings, so a
 * keyword inside a name is a keyword (`SCORE` is `SC OR E`, as on the
 * machine), `?` is `PRINT`, and nothing is tokenised in strings, after `REM`,
 * or in `DATA` up to the next `:`.
 *
 * Text is read as [Petscii]: letters in either case are the C64's capitals, so
 * `print` is `PRINT`.
 */
object BasicTokeniser {
    /** The highest line number BASIC allows. */
    const val MAX_LINE_NUMBER = 63999

    /** The longest tokenised line BASIC can run and LIST, without its link, line number and end marker. */
    const val MAX_LINE_BYTES = 250

    /** Where BASIC keeps its program. */
    const val BASIC_START = 0x0801

    /**
     * The program as it lies in memory from [BASIC_START]: each line is the
     * address of the next line, the line number (both low byte first), its
     * text and a 0; a link of 0 ends it.
     *
     * @throws SourceError for a line BASIC couldn't hold.
     */
    fun tokenise(source: String): ByteArray {
        val program = ArrayList<Byte>()
        var address = BASIC_START
        var previous = -1
        for ((index, rawLine) in source.lines().withIndex()) {
            val lineNumber = index + 1
            val text = Petscii.encode(rawLine, lineNumber).toList().dropWhile { it == SPACE }.dropLastWhile { it == SPACE }
            if (text.isEmpty()) continue
            val (number, rest) = splitLineNumber(text, lineNumber, previous)
            if (rest.isEmpty()) throw SourceError(lineNumber, "Line $number has nothing after its number; typed, that deletes the line")
            val tokens = tokeniseLine(rest)
            if (tokens.size > MAX_LINE_BYTES) {
                throw SourceError(lineNumber, "Line too long for BASIC: ${tokens.size} bytes once tokenised, at most $MAX_LINE_BYTES")
            }
            address += 2 + 2 + tokens.size + 1
            program += address.toByte()
            program += (address shr 8).toByte()
            program += number.toByte()
            program += (number shr 8).toByte()
            program += tokens
            program += 0
            previous = number
        }
        program += 0
        program += 0
        return program.toByteArray()
    }

    /**
     * The line number, given or the next free one, and the text after it. As
     * BASIC reads it, spaces between the digits are skipped, and so are those
     * after them.
     */
    private fun splitLineNumber(text: List<Int>, lineNumber: Int, previous: Int): Pair<Int, List<Int>> {
        if (!isDigit(text[0])) {
            val number = if (previous < 0) 10 else previous + 10
            if (number > MAX_LINE_NUMBER) throw SourceError(lineNumber, "No line numbers left after $previous")
            return number to text
        }
        var end = 0
        var number = 0L
        while (end < text.size && (isDigit(text[end]) || text[end] == SPACE)) {
            if (isDigit(text[end])) number = minOf(number * 10 + (text[end] - '0'.code), MAX_LINE_NUMBER + 1L)
            end++
        }
        if (number > MAX_LINE_NUMBER) throw SourceError(lineNumber, "Line numbers go up to $MAX_LINE_NUMBER")
        if (number <= previous) throw SourceError(lineNumber, "Line $number comes after line $previous; line numbers must go up")
        return number.toInt() to text.subList(end, text.size)
    }

    /**
     * Tokenises one line's PETSCII text, after its line number. Follows BASIC's
     * tokeniser (CRUNCH, at `$A579`) step by step.
     */
    internal fun tokeniseLine(text: List<Int>): List<Byte> {
        val out = ArrayList<Byte>(text.size)
        var i = 0
        var data = false

        while (i < text.size) {
            val c = text[i]
            when {
                // Shifted characters outside strings are dropped, all but π.
                c >= 0x80 && c != PI -> { i++; continue }
                c == QUOTE -> {
                    out += text[i++].toByte()
                    while (i < text.size && text[i] != QUOTE) out += text[i++].toByte()
                    if (i < text.size) out += text[i++].toByte()
                    continue
                }
            }
            val byte = when {
                c == SPACE || c == PI || data -> { i++; c }
                c == '?'.code -> { i++; BasicKeywords.PRINT }
                c in '0'.code..';'.code -> { i++; c }
                else -> matchKeyword(text, i)?.let { (token, length) -> i += length; token } ?: run { i++; c }
            }
            out += byte.toByte()
            when (byte) {
                ':'.code -> data = false
                BasicKeywords.DATA -> data = true
                BasicKeywords.REM -> while (i < text.size) out += text[i++].toByte()
            }
        }
        return out
    }

    /** Tokenises one line of source text; for tests. */
    internal fun tokeniseLine(text: String): List<Byte> = tokeniseLine(Petscii.encode(text, 1).toList())

    /** The token of the first keyword in BASIC's table that [text] has at [start], and its length, or null. */
    private fun matchKeyword(text: List<Int>, start: Int): Pair<Int, Int>? {
        for ((index, keyword) in BasicKeywords.all.withIndex()) {
            if (start + keyword.length > text.size) continue
            if (keyword.indices.all { text[start + it] == Petscii.code(keyword[it]) }) {
                return BasicKeywords.FIRST_TOKEN + index to keyword.length
            }
        }
        return null
    }

    private fun isDigit(c: Int) = c in '0'.code..'9'.code

    private const val SPACE = 0x20
    private const val QUOTE = 0x22
    private const val PI = 0xFF
}
