// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import c64slop.cpu.AddressingMode
import c64slop.cpu.AddressingMode.ABSOLUTE
import c64slop.cpu.AddressingMode.ABSOLUTE_X
import c64slop.cpu.AddressingMode.ABSOLUTE_Y
import c64slop.cpu.AddressingMode.ACCUMULATOR
import c64slop.cpu.AddressingMode.IMMEDIATE
import c64slop.cpu.AddressingMode.IMPLIED
import c64slop.cpu.AddressingMode.INDEXED_INDIRECT
import c64slop.cpu.AddressingMode.INDIRECT
import c64slop.cpu.AddressingMode.INDIRECT_INDEXED
import c64slop.cpu.AddressingMode.RELATIVE
import c64slop.cpu.AddressingMode.ZERO_PAGE
import c64slop.cpu.AddressingMode.ZERO_PAGE_X
import c64slop.cpu.AddressingMode.ZERO_PAGE_Y
import c64slop.cpu.Opcodes

/** One instruction of an [Assembly]: its [address] and [size] in bytes, and the source [line] (from 1) it is on. */
data class AssembledLine(val address: Int, val size: Int, val line: Int)

/**
 * Machine code from [Assembler.assemble]: [code] runs from [start]. [symbols]
 * are its labels and constants, and [labels] the names of the labels among them.
 * [lines] has every instruction in source order, for a debugger; data has none.
 */
class Assembly(
    val start: Int,
    val code: ByteArray,
    val symbols: Map<String, Int>,
    val labels: Set<String> = emptySet(),
    val lines: List<AssembledLine> = emptyList(),
) {
    /** The address after the last byte. */
    val end: Int get() = start + code.size
}

/**
 * A 6502 assembler in the syntax of C64 assemblers and listings, so code from
 * books and magazines can be typed in as printed:
 *
 * ```
 * chrout = $FFD2
 * * = $C000
 * start   LDX #0
 * loop    LDA text,X
 *         BEQ done
 *         JSR chrout
 *         INX
 *         BNE loop
 * done    RTS
 * text    .text "HELLO", 13, 0
 * ```
 *
 * - A label starts the line: `loop` or `loop:`, at the address in `*`. It can
 *   share the line with an instruction. A label can't be a mnemonic.
 * - `name = expression` sets a constant, and `* = expression` sets where code
 *   goes next. Set `*` before the first instruction; set it again to start
 *   another block.
 * - One statement a line. `;` starts a comment, which runs to the end of the line.
 * - Operands are expressions; see [Expression]. `#<label` and `#>label` are its
 *   low and high byte. Mnemonics, `A` for the accumulator and `X` and `Y` may
 *   be any case; labels are case sensitive.
 * - `.byte` stores bytes, `.word` 16-bit words low byte first, and `.text`
 *   strings; each takes a list separated by commas, and `.byte` and `.text`
 *   take both numbers and strings, in PETSCII as [Petscii] reads them.
 * - The documented opcodes only.
 *
 * Two passes, so a label can be used before it is defined. An operand that
 * fits in a byte in the first pass gets zero page addressing; one that names a
 * label further on gets absolute, and keeps it, so the code doesn't move
 * between passes. Each name can be set once (`*` apart), and every mistake is
 * an error with its line number.
 */
object Assembler {
    /**
     * @throws SourceError for the first mistake found.
     */
    fun assemble(source: String): Assembly {
        val statements = split(source)
        // The first pass fixes every instruction's size, so labels don't move
        // after it. More passes work out constants that depend on labels further
        // on; the last one checks that everything is known.
        var pass = Pass(null, strict = false).apply { run(statements) }
        for (count in 2..MAX_PASSES) {
            if (pass.unresolvedUses == 0) break
            val next = Pass(pass, strict = false).apply { run(statements) }
            if (next.unresolvedUses >= pass.unresolvedUses) break
            pass = next
        }
        return Pass(pass, strict = true).apply { run(statements) }.result()
    }

    private const val MAX_PASSES = 16

    private class Statement(val line: Int, val text: String)

    /** Every statement in [source], in order, without comments. */
    private fun split(source: String): List<Statement> {
        val statements = mutableListOf<Statement>()
        for ((index, line) in source.lines().withIndex()) {
            val end = scan(line) { c, _ -> c == ';' } ?: line.length
            val text = line.substring(0, end).trim()
            if (text.isNotEmpty()) statements += Statement(index + 1, text)
        }
        return statements
    }

    /**
     * One pass over the source. Each after the first gets the one before, for
     * the names further on and the first pass's choices of mode. A [strict]
     * pass reports any name that is still unknown.
     */
    private class Pass(private val previous: Pass?, private val strict: Boolean) {
        val names = mutableMapOf<String, Int>()
        private val definedAt = mutableMapOf<String, Int>()
        val unresolved = mutableSetOf<String>()
        private var pc: Int? = null

        /** Expressions that used a name not yet known. */
        var unresolvedUses = 0
            private set

        /** The mode each instruction got, in order: the second pass keeps the first's. */
        val modes = mutableListOf<AddressingMode>()
        private var instructionCount = 0

        private val memory = IntArray(0x10000) { -1 }
        private val labels = mutableSetOf<String>()
        private val lines = mutableListOf<AssembledLine>()
        private var line = 0

        fun run(statements: List<Statement>) {
            for (statement in statements) {
                line = statement.line
                try {
                    statement(statement.text)
                } catch (e: IllegalArgumentException) {
                    throw SourceError(line, e.message ?: "Syntax error")
                }
            }
        }

        fun result(): Assembly {
            val start = memory.indexOfFirst { it >= 0 }
            if (start < 0) throw SourceError(line, "Nothing was assembled")
            val end = memory.indexOfLast { it >= 0 } + 1
            val code = ByteArray(end - start) { memory[start + it].coerceAtLeast(0).toByte() }
            return Assembly(start, code, names.toMap(), labels, lines)
        }

        private fun statement(text: String) {
            SET_PC.matchEntire(text)?.let { match ->
                setPc(match.groupValues[1])
                return
            }
            ASSIGNMENT.matchEntire(text)?.let { match ->
                assign(match.groupValues[1], match.groupValues[2])
                return
            }
            var rest = text
            while (true) {
                val match = LABEL.matchAt(rest, 0) ?: break
                define(match.groupValues[1], currentPc(), resolved = true)
                labels += match.groupValues[1]
                rest = rest.substring(match.range.last + 1).trim()
            }
            BARE_LABEL.matchEntire(rest)?.let { match ->
                val name = match.groupValues[1]
                if (!isMnemonic(name)) {
                    val after = match.groupValues[2].trim()
                    if (after.isNotEmpty() && !after.startsWith('.') && !isInstruction(after)) {
                        throw IllegalArgumentException("Not an instruction: $text")
                    }
                    define(name, currentPc(), resolved = true)
                    labels += name
                    rest = after
                }
            }
            if (rest.isEmpty()) return
            when {
                rest.startsWith('.') -> directive(rest)
                isInstruction(rest) -> instruction(rest.substring(0, 3).uppercase(), rest.substring(3).trim())
                else -> throw IllegalArgumentException("Not an instruction: $rest")
            }
        }

        private fun setPc(expression: String) {
            val value = Expression(expression, ::lookup)
            val number = value.number()
            // Code can't move between passes, so * must be known in the first.
            if (value.unresolved) {
                throw IllegalArgumentException("* can't use ${value.unknownNames.first()}: set it before this line")
            }
            if (number !in 0..0xFFFF) throw IllegalArgumentException("* must be from \$0000 to \$FFFF, not ${hex(number)}")
            pc = number
        }

        private fun assign(name: String, expression: String) {
            val value = Expression(expression, ::lookup)
            val number = value.number()
            if (value.unresolved) {
                if (strict) unknown(value)
                unresolvedUses++
            }
            define(name, number, resolved = !value.unresolved)
        }

        private fun define(name: String, value: Int, resolved: Boolean) {
            if (isMnemonic(name)) throw IllegalArgumentException("$name is a mnemonic, so it can't be a name")
            definedAt[name]?.let { throw IllegalArgumentException("$name is already defined, on line $it") }
            definedAt[name] = line
            names[name] = value
            if (!resolved) unresolved += name
            val before = previous?.names?.get(name)
            if (before != null && before != value && name !in previous!!.unresolved) {
                throw IllegalArgumentException("$name moved from ${hex(before)} to ${hex(value)} between passes")
            }
        }

        private fun lookup(name: String): Int? = when {
            name == "*" -> currentPc()
            name in names -> names[name].takeIf { name !in unresolved }
            // A name further on, as the pass before found it.
            else -> previous?.let { pass -> pass.names[name].takeIf { name !in pass.unresolved } }
        }

        private fun unknown(value: Expression): Nothing =
            throw IllegalArgumentException("No such label or constant: ${value.unknownNames.first()}")

        /**
         * Works out [text], and whether it was known. A value that isn't known
         * yet is 0, which every operand accepts, so a guess can't be reported
         * as out of range; a strict pass reports the unknown name instead.
         */
        private fun evaluate(text: String): Pair<Int, Boolean> {
            val value = Expression(text, ::lookup)
            val number = value.number()
            if (!value.unresolved) return number to true
            if (strict) unknown(value)
            unresolvedUses++
            return 0 to false
        }

        private fun currentPc(): Int = pc ?: throw IllegalArgumentException("Set * first, as in * = \$C000")

        private fun emit(byte: Int) {
            val address = currentPc()
            if (address > 0xFFFF) throw IllegalArgumentException("The code runs past \$FFFF")
            if (memory[address] >= 0) throw IllegalArgumentException("${hex(address)} is assembled twice")
            memory[address] = byte and 0xFF
            pc = address + 1
        }

        private fun directive(text: String) {
            val name = text.drop(1).takeWhile { it.isLetter() }
            val operand = text.substring(1 + name.length)
            if (name.isEmpty() || operand.isNotEmpty() && !operand[0].isWhitespace()) {
                throw IllegalArgumentException("Bad directive: $text")
            }
            when (name.lowercase()) {
                "byte", "text" -> data(name, operand, bytes = 1)
                "word" -> data(name, operand, bytes = 2)
                else -> throw IllegalArgumentException("Unknown directive .$name: there are .byte, .word and .text")
            }
        }

        private fun data(directive: String, operand: String, bytes: Int) {
            if (operand.isBlank()) throw IllegalArgumentException(".$directive needs a value")
            for (item in splitTopLevel(operand, ',')) {
                if (item.length >= 2 && item.startsWith('"') && item.endsWith('"') && bytes == 1) {
                    string(item).forEach(::emit)
                    continue
                }
                val (value, _) = evaluate(item)
                val (min, max) = if (bytes == 1) -0x80 to 0xFF else -0x8000 to 0xFFFF
                if (value !in min..max) throw IllegalArgumentException("${hex(value)} doesn't fit in .$directive")
                repeat(bytes) { emit(value ushr (8 * it)) }
            }
        }

        /** The PETSCII codes of the string literal [item], which writes a quote inside it as `""`. */
        private fun string(item: String): List<Int> {
            val text = item.substring(1, item.length - 1)
            if (text.replace("\"\"", "").contains('"')) throw IllegalArgumentException("Write a quote inside a string as \"\": $item")
            return text.replace("\"\"", "\"").map { char ->
                Petscii.code(char) ?: throw IllegalArgumentException("The C64 has no character '$char'")
            }
        }

        private fun instruction(mnemonic: String, operand: String) {
            val available = Opcodes.modes(mnemonic)
            val (mode, value) = operandMode(mnemonic, operand, available)
            lines += AssembledLine(currentPc(), 1 + Opcodes.operandLength(mode), line)
            emit(Opcodes.find(mnemonic, mode)!!)
            when (Opcodes.operandLength(mode)) {
                1 -> emit(value)
                2 -> { emit(value); emit(value shr 8) }
            }
        }

        /** The addressing mode and operand value for [operand]. */
        private fun operandMode(mnemonic: String, operand: String, available: Set<AddressingMode>): Pair<AddressingMode, Int> {
            fun need(mode: AddressingMode): AddressingMode =
                mode.takeIf { it in available } ?: throw IllegalArgumentException("$mnemonic can't be used ${describe(mode)}")

            if (operand.isEmpty()) {
                return when {
                    IMPLIED in available -> IMPLIED to 0
                    ACCUMULATOR in available -> ACCUMULATOR to 0
                    else -> throw IllegalArgumentException("$mnemonic needs an operand")
                }
            }
            if (operand.equals("A", ignoreCase = true) && ACCUMULATOR in available) return ACCUMULATOR to 0
            if (IMPLIED in available) throw IllegalArgumentException("$mnemonic takes no operand")
            if (operand.startsWith('#')) {
                val mode = need(IMMEDIATE)
                val (value, _) = evaluate(operand.substring(1))
                if (value !in 0..0xFF) throw IllegalArgumentException("#${hex(value)} isn't a byte")
                return mode to value
            }
            if (RELATIVE in available) {
                val (target, known) = evaluate(operand)
                val offset = target - (currentPc() + 2)
                if (strict && offset !in -128..127) {
                    throw IllegalArgumentException("Branch out of range: ${hex(target)} is ${offset} bytes away, at most -128 to 127")
                }
                return RELATIVE to if (known) offset else 0
            }
            if (operand.startsWith('(')) {
                val close = matchingParen(operand)
                val inner = operand.substring(1, close)
                val after = operand.substring(close + 1).trim()
                val innerParts = splitTopLevel(inner, ',')
                when {
                    after.isEmpty() && innerParts.size == 2 && innerParts[1].equals("X", ignoreCase = true) ->
                        return need(INDEXED_INDIRECT) to zeroPage(innerParts[0], "($mnemonic (zp,X))")
                    after.isEmpty() && innerParts.size == 1 -> {
                        val mode = need(INDIRECT)
                        return mode to address(inner)
                    }
                    INDEX_Y.matches(after) && innerParts.size == 1 ->
                        return need(INDIRECT_INDEXED) to zeroPage(inner, "($mnemonic (zp),Y)")
                }
                // Brackets in an ordinary expression, as in (base+1)*2,X.
            }
            val parts = splitTopLevel(operand, ',')
            val index = if (parts.size == 2) parts[1].uppercase() else null
            if (parts.size > 2 || index != null && index != "X" && index != "Y") {
                throw IllegalArgumentException("Bad operand: $operand")
            }
            val (zeroPageMode, absoluteMode) = when (index) {
                "X" -> ZERO_PAGE_X to ABSOLUTE_X
                "Y" -> ZERO_PAGE_Y to ABSOLUTE_Y
                else -> ZERO_PAGE to ABSOLUTE
            }
            if (zeroPageMode !in available && absoluteMode !in available) need(absoluteMode)
            val (value, known) = evaluate(parts[0])
            if (value !in 0..0xFFFF) throw IllegalArgumentException("${hex(value)} isn't an address")
            val number = instructionCount++
            val mode = if (previous != null) {
                previous.modes[number]
            } else {
                when {
                    zeroPageMode in available && (known && value <= 0xFF || absoluteMode !in available) -> zeroPageMode
                    else -> absoluteMode
                }
            }
            modes += mode
            if (Opcodes.operandLength(mode) == 1 && value > 0xFF) {
                throw IllegalArgumentException("$mnemonic ${index?.let { "zp,$it" } ?: "zp"} needs a zero page address, not ${hex(value)}")
            }
            return mode to value
        }

        private fun zeroPage(expression: String, form: String): Int {
            val (value, _) = evaluate(expression)
            if (value !in 0..0xFF) throw IllegalArgumentException("$form needs a zero page address, not ${hex(value)}")
            return value
        }

        private fun address(expression: String): Int {
            val (value, _) = evaluate(expression)
            if (value !in 0..0xFFFF) throw IllegalArgumentException("${hex(value)} isn't an address")
            return value
        }
    }

    private val SET_PC = Regex("""\*\s*=(.*)""")
    private val ASSIGNMENT = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)""")
    private val LABEL = Regex("""([A-Za-z_][A-Za-z0-9_]*)\s*:""")
    private val BARE_LABEL = Regex("""([A-Za-z_][A-Za-z0-9_]*)(\s.*)?""")
    private val INDEX_Y = Regex("""\s*,\s*[Yy]\s*""")

    private fun isMnemonic(word: String) = word.length == 3 && word.uppercase() in Opcodes.mnemonics

    /** True if [text] starts with a mnemonic on its own, as in `LDA #1` or `RTS`. */
    private fun isInstruction(text: String) =
        text.length >= 3 && isMnemonic(text.substring(0, 3)) && (text.length == 3 || !Expression.isNameChar(text[3]))

    private fun describe(mode: AddressingMode): String = when (mode) {
        IMMEDIATE -> "with # (immediate)"
        INDIRECT -> "with (address) (indirect)"
        INDEXED_INDIRECT -> "with (zp,X)"
        INDIRECT_INDEXED -> "with (zp),Y"
        ABSOLUTE_X, ZERO_PAGE_X -> "with ,X"
        ABSOLUTE_Y, ZERO_PAGE_Y -> "with ,Y"
        else -> "with an address"
    }

    /**
     * The index of the first character of [text] outside strings and character
     * literals such as `';'` for which [found] is true, given the bracket depth; null if none.
     */
    private fun scan(text: String, found: (Char, Int) -> Boolean): Int? {
        var depth = 0
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '"' -> inString = !inString
                inString -> {}
                c == '\'' && text.getOrNull(i + 2) == '\'' -> { i += 3; continue }
                else -> {
                    if (c == '(') depth++
                    if (c == ')') depth--
                    if (found(c, depth)) return i
                }
            }
            i++
        }
        return null
    }

    /** Where the bracket that opens [text] closes. */
    private fun matchingParen(text: String): Int =
        scan(text) { c, depth -> c == ')' && depth == 0 } ?: throw IllegalArgumentException("Missing ')'")

    /** [text] split at each [separator] outside brackets and strings, each part trimmed. */
    private fun splitTopLevel(text: String, separator: Char): List<String> {
        val parts = mutableListOf<String>()
        var start = 0
        while (true) {
            val rest = text.substring(start)
            val at = scan(rest) { c, depth -> c == separator && depth == 0 } ?: break
            parts += rest.substring(0, at).trim()
            start += at + 1
        }
        parts += text.substring(start).trim()
        return parts
    }

    private fun hex(value: Int): String =
        if (value < 0) "-$" + (-value.toLong()).toString(16).uppercase() else "$" + value.toString(16).uppercase()
}
