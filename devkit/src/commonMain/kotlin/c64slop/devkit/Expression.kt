// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

/**
 * Reads and works out an expression in an assembler operand, in the notation
 * of C64 assemblers: `table+2*count`, `<message`, `$D020`, `%1010`, `'A'` or
 * `*+3`. Integers only, 32 bits.
 *
 * Operators, loosest first: `|`; `^`; `&`; `<<` `>>`; `+` `-`; `*` `/`; then
 * unary `-`, `+` and `~` (not). Numbers are decimal, hex after `$`, or binary
 * after `%`. `'A'` (or `"A"`) is a character's PETSCII code. `*` on its own is
 * the address the next byte goes to. Brackets group.
 *
 * `<` and `>` at the start take the low and high byte of everything after
 * them, as in `LDA #<message` and `LDA #>message`: `<table+1` is the low byte
 * of table+1.
 *
 * Names come from [lookup], which also gives `*`. A name it doesn't know yet,
 * such as a label further on, counts as 0 and sets [unresolved], for the
 * assembler's first pass.
 */
internal class Expression(
    private val text: String,
    private val lookup: (String) -> Int?,
) {
    private var pos = 0

    /** True if a name was not known; the value is then a guess. */
    var unresolved = false
        private set

    /** Names that were not known, for the error in the last pass. */
    val unknownNames = mutableListOf<String>()

    /** Reads a whole number expression, to the end of the text. */
    fun number(): Int {
        val value = byteSelect()
        expectEnd()
        return value
    }

    private fun expectEnd() {
        skipSpaces()
        if (pos < text.length) fail("Unexpected '${text.substring(pos)}'")
    }

    private fun byteSelect(): Int {
        skipSpaces()
        return when (peek()) {
            '<' -> { pos++; or() and 0xFF }
            '>' -> { pos++; (or() shr 8) and 0xFF }
            else -> or()
        }
    }

    private fun or(): Int {
        var value = xor()
        while (operator("|")) value = value or xor()
        return value
    }

    private fun xor(): Int {
        var value = and()
        while (operator("^")) value = value xor and()
        return value
    }

    private fun and(): Int {
        var value = shift()
        while (operator("&")) value = value and shift()
        return value
    }

    private fun shift(): Int {
        var value = sum()
        while (true) {
            value = when {
                operator("<<") -> value shl sum()
                operator(">>") -> value shr sum()
                else -> return value
            }
        }
    }

    private fun sum(): Int {
        var value = product()
        while (true) {
            value = when {
                operator("+") -> value + product()
                operator("-") -> value - product()
                else -> return value
            }
        }
    }

    private fun product(): Int {
        var value = unary()
        while (true) {
            value = when {
                operator("*") -> value * unary()
                operator("/") -> divide(value, unary())
                else -> return value
            }
        }
    }

    private fun divide(a: Int, b: Int): Int {
        if (b != 0) return a / b
        // A label further on is 0 in the first pass: don't complain about that yet.
        if (unresolved) return 0
        fail("Division by zero")
    }

    private fun unary(): Int {
        skipSpaces()
        return when (peek()) {
            '-' -> { pos++; -unary() }
            '+' -> { pos++; unary() }
            '~' -> { pos++; unary().inv() }
            else -> primary()
        }
    }

    private fun primary(): Int {
        skipSpaces()
        val c = peek() ?: fail("Missing a number")
        return when {
            c == '(' -> {
                pos++
                val value = byteSelect()
                expect(')')
                value
            }
            c == '$' -> digits(16, "hex", "0123456789ABCDEF")
            c == '%' -> digits(2, "binary", "01")
            c.isDigit() -> {
                val start = pos
                while (pos < text.length && text[pos].isDigit()) pos++
                if (peek() == '.') fail("Only whole numbers in the assembler")
                text.substring(start, pos).toIntOrNull() ?: fail("${text.substring(start, pos)} is too big")
            }
            c == '\'' || c == '"' -> {
                val char = text.getOrNull(pos + 1)
                if (char == null || text.getOrNull(pos + 2) != c) fail("A character is one letter between quotes, as in 'A'")
                pos += 3
                Petscii.code(char) ?: fail("The C64 has no character '$char'")
            }
            c == '*' -> {
                pos++
                lookup("*") ?: fail("Set * first, as in * = \$C000")
            }
            isNameStart(c) -> {
                val start = pos
                while (pos < text.length && isNameChar(text[pos])) pos++
                val name = text.substring(start, pos)
                lookup(name) ?: run {
                    unresolved = true
                    unknownNames += name
                    0
                }
            }
            else -> fail("Unexpected '${text.substring(pos)}'")
        }
    }

    private fun digits(radix: Int, what: String, allowed: String): Int {
        val prefix = text[pos++]
        val start = pos
        while (pos < text.length && text[pos].uppercaseChar() in allowed) pos++
        val digits = text.substring(start, pos)
        if (digits.isEmpty()) fail("Missing $what digits after $prefix")
        return digits.toLongOrNull(radix)?.takeIf { it <= 0xFFFFFFFFL }?.toInt() ?: fail("$prefix$digits is too big")
    }

    /** Takes [symbol] if it is next. */
    private fun operator(symbol: String): Boolean {
        skipSpaces()
        if (!text.startsWith(symbol, pos)) return false
        pos += symbol.length
        return true
    }

    private fun expect(char: Char) {
        skipSpaces()
        if (peek() != char) fail("Missing '$char'")
        pos++
    }

    private fun peek(): Char? = text.getOrNull(pos)

    private fun skipSpaces() {
        while (pos < text.length && (text[pos] == ' ' || text[pos] == '\t')) pos++
    }

    private fun fail(message: String): Nothing = throw IllegalArgumentException(message)

    companion object {
        fun isNameStart(c: Char) = c in 'A'..'Z' || c in 'a'..'z' || c == '_'

        fun isNameChar(c: Char) = isNameStart(c) || c.isDigit()
    }
}
