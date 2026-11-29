// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BasicTokeniserTest {
    /** One line's text as hex, after its line number, as BASIC stores it. */
    private fun line(text: String): String =
        BasicTokeniser.tokeniseLine(text).joinToString(" ") { (it.toInt() and 0xFF).toString(16).uppercase().padStart(2, '0') }

    private fun hex(text: String): String =
        text.map { it.code.toString(16).uppercase().padStart(2, '0') }.joinToString(" ")

    private fun lineNumbers(program: ByteArray): List<Int> {
        val numbers = mutableListOf<Int>()
        var offset = 0
        fun word(at: Int) = (program[at].toInt() and 0xFF) or ((program[at + 1].toInt() and 0xFF) shl 8)
        while (word(offset) != 0) {
            numbers += word(offset + 2)
            offset = word(offset) - BasicTokeniser.BASIC_START
        }
        return numbers
    }

    @Test
    fun storesLinesWithLinksNumbersAndEndMarkers() {
        val program = BasicTokeniser.tokenise("10 PRINT\n20 END\n")
        assertEquals(
            listOf(0x07, 0x08, 0x0A, 0x00, 0x99, 0x00, 0x0D, 0x08, 0x14, 0x00, 0x80, 0x00, 0x00, 0x00),
            program.map { it.toInt() and 0xFF },
        )
    }

    @Test
    fun numbersLinesThatHaveNone() {
        assertEquals(listOf(10, 20, 100, 110), lineNumbers(BasicTokeniser.tokenise("PRINT\n\n  \nEND\n100 STOP\nCLR")))
        // As BASIC reads them: spaces between digits and after them don't count.
        assertEquals(listOf(1020), lineNumbers(BasicTokeniser.tokenise("  10 20   PRINT   ")))
        assertEquals(
            listOf(0x09, 0x08, 0xFC, 0x03, 0x99, 0x20, 0x41, 0x00, 0x00, 0x00),
            BasicTokeniser.tokenise("1020   PRINT A   ").map { it.toInt() and 0xFF },
        )
    }

    @Test
    fun refusesLinesBasicCantHold() {
        val error = assertFailsWith<SourceError> { BasicTokeniser.tokenise("20 PRINT\n10 END") }
        assertEquals(2, error.line)
        assertFailsWith<SourceError> { BasicTokeniser.tokenise("64000 END") }
        assertFailsWith<SourceError> { BasicTokeniser.tokenise("PRINT \"é\"") }
        assertFailsWith<SourceError> { BasicTokeniser.tokenise("PRINT \"{CLR}\"") }
        assertFailsWith<SourceError> { BasicTokeniser.tokenise("100") }
        assertFailsWith<SourceError> { BasicTokeniser.tokenise("REM " + "X".repeat(250)) }
    }

    @Test
    fun followsBasicsRulesForWhatIsAKeyword() {
        assertEquals("99 58", line("PRINTX"))
        // Keywords count wherever they start, even inside a name, as on the C64.
        assertEquals("53 43 B0 45", line("SCORE"))
        assertEquals("81 54 B2 31 A4 31 30", line("FORT=1TO10"))
        // The first keyword in the table wins: GOTO before GO, INPUT# before INPUT.
        assertEquals("89 31 30 3A CB 20 A4 20 31 30", line("GOTO10:GO TO 10"))
        assertEquals("84 31 2C 41", line("INPUT#1,A"))
        assertEquals("99 20 99", line("? PRINT"))
        assertEquals("99 20 " + hex("\"PRINT\""), line("PRINT \"PRINT\""))
        assertEquals("8F " + hex(" PRINT: GOTO 10"), line("REM PRINT: GOTO 10"))
        // DATA is kept as typed up to the next colon.
        assertEquals("83 " + hex(" PRINT,\"GOTO\",10") + " 3A 99", line("DATA PRINT,\"GOTO\",10:PRINT"))
        assertEquals("C7 28 36 35 29 AA 41 24", line("CHR$(65)+A$"))
        assertEquals("A3 33 29 3B A6 32 29", line("TAB(3);SPC(2)"))
    }

    @Test
    fun readsTextAsTheC64sCharacterSet() {
        // Either case is the C64's capitals; π, £, ↑ and ← have their ASCII stand-ins.
        assertEquals(line("PRINT \"HELLO\""), line("print \"hello\""))
        assertEquals("99 20 22 5C 5C 5E 5E 5F 5F 22", line("PRINT \"\\£^↑_←\""))
        assertEquals("58 B2 FF AC 32 AE 33", line("X=π*2^3"))
    }
}
