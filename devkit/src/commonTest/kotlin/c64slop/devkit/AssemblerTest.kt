// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import c64slop.cpu.AddressingMode
import c64slop.cpu.Disassembler
import c64slop.cpu.Opcodes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AssemblerTest {
    private fun bytes(source: String): List<Int> = Assembler.assemble(source).code.map { it.toInt() and 0xFF }

    @Test
    fun instructionsKnowTheirSourceLines() {
        val assembly = Assembler.assemble("""
            ; comment
            chr = 65
            * = ${'$'}C000
            start   LDA #chr
                    JSR out
            text    .text "HI"
            out:
                    RTS
        """.trimIndent())
        assertEquals(
            listOf(AssembledLine(0xC000, 2, 4), AssembledLine(0xC002, 3, 5), AssembledLine(0xC007, 1, 8)),
            assembly.lines,
        )
        assertEquals(setOf("start", "text", "out"), assembly.labels)
    }

    private fun error(source: String): SourceError = assertFailsWith<SourceError> { Assembler.assemble(source) }

    @Test
    fun assemblesEveryDocumentedOpcodeAsTheDisassemblerListsIt() {
        var checked = 0
        for (opcode in 0..0xFF) {
            val memory = intArrayOf(opcode, 0x34, 0x12)
            val instruction = Disassembler({ memory.getOrElse(it - 0x1000) { 0 } }).instruction(0x1000)
            if (!instruction.documented) continue
            val assembled = bytes("*=\$1000\n${instruction.text}")
            assertEquals(instruction.bytes, assembled, instruction.text)
            checked++
        }
        assertEquals(151, checked)
    }

    @Test
    fun assemblesTheExampleInTheDocumentation() {
        val assembly = Assembler.assemble(
            """
            chrout = ${'$'}FFD2
            * = ${'$'}C000
            start   LDX #0
            loop    LDA text,X
                    BEQ done
                    JSR chrout
                    INX
                    BNE loop
            done    RTS
            text    .text "HELLO", 13, 0
            """.trimIndent(),
        )
        assertEquals(0xC000, assembly.start)
        assertEquals(
            listOf(
                0xA2, 0x00, // LDX #0
                0xBD, 0x0E, 0xC0, // LDA text,X: absolute, as text is further on
                0xF0, 0x06, // BEQ done
                0x20, 0xD2, 0xFF, // JSR chrout
                0xE8, // INX
                0xD0, 0xF5, // BNE loop
                0x60, // RTS
            ) + "HELLO".map { it.code } + listOf(13, 0),
            assembly.code.map { it.toInt() and 0xFF },
        )
        assertEquals(0xC002, assembly.symbols["loop"])
        assertEquals(0xFFD2, assembly.symbols["chrout"])
    }

    @Test
    fun choosesZeroPageWhenTheAddressIsKnownToFit() {
        assertEquals(listOf(0xA5, 0xFB, 0xAD, 0x00, 0x30), bytes("zp=\$FB\n*=\$2000\nLDA zp\nLDA \$3000"))
        // A label further on gets absolute addressing, even if it turns out to fit.
        assertEquals(listOf(0xAD, 0x03, 0x00, 0x00), bytes("*=0\nLDA later\nlater BRK"))
        // STX zp,Y has no absolute form.
        assertEquals(listOf(0x96, 0x80), bytes("*=\$2000\nSTX \$80,Y"))
    }

    @Test
    fun readsExpressions() {
        val code = bytes(
            """
            *=${'$'}1234
            here
            LDA #<here
            LDX #>here
            LDY #'A'
            LDA #(3+4)*2
            LDA #${'$'}FF & ~15
            LDA #-1 & ${'$'}FF
            LDA #%1010 | 1 << 4
            LDA #<here+${'$'}100
            LDA #>here+${'$'}100
            .text "QUOTE "" MARK", 13
            .word here, *
            .byte 1, 2, 3, "A", ';'
            """.trimIndent(),
        )
        assertEquals(
            listOf(0xA9, 0x34, 0xA2, 0x12, 0xA0, 0x41, 0xA9, 14, 0xA9, 0xF0, 0xA9, 0xFF, 0xA9, 0x1A, 0xA9, 0x34, 0xA9, 0x13) +
                "QUOTE \" MARK\r".map { it.code } + listOf(0x34, 0x12, 0x55, 0x12, 1, 2, 3, 0x41, 0x3B),
            code,
        )
    }

    @Test
    fun readsStatementsAndComments() {
        // Any case for mnemonics, labels with or without a colon, ; comments, and *.
        val code = bytes("*=\$900 ; start\na: lda #1\nb STA \$FB ; store: it\nasl A ; shift\nJMP a\nJMP (*)\nc:")
        assertEquals(listOf(0xA9, 1, 0x85, 0xFB, 0x0A, 0x4C, 0x00, 0x09, 0x6C, 0x08, 0x09), code)
        assertEquals(0x0902, Assembler.assemble("*=\$900\nNOP\nNOP\nhere = *").symbols["here"])
    }

    @Test
    fun resolvesConstantsThatDependOnLabelsFurtherOn() {
        val code = bytes("*=\$2000\nLDA #length\nlength = finish - start\nstart .byte 0,0,0\nfinish")
        assertEquals(listOf(0xA9, 3, 0, 0, 0), code)
    }

    @Test
    fun assemblesSeparateBlocksWithGapsBetween() {
        val assembly = Assembler.assemble("*=\$2000\nRTS\n*=\$2003\nBRK")
        assertContentEquals(byteArrayOf(0x60, 0, 0, 0), assembly.code)
    }

    @Test
    fun reportsMistakesWithTheirLine() {
        assertEquals(2, error("*=\$2000\nLDA nowhere").line)
        assertTrue("nowhere" in error("*=\$2000\nLDA nowhere").reason)
        assertTrue("Set *" in error("LDA #1").reason)
        assertTrue("isn't a byte" in error("*=0\nLDA #256").reason)
        assertTrue("out of range" in error("*=\$2000\nback\n*=\$2100\nBNE back").reason)
        assertTrue("already defined" in error("*=0\na\na").reason)
        assertTrue("assembled twice" in error("*=0\nNOP\n*=0\nNOP").reason)
        assertTrue("Not an instruction" in error("*=0\nFOO BAR").reason)
        assertTrue("Not an instruction" in error("*=0\nLAD #1").reason)
        assertTrue("Unknown directive" in error("*=0\n.org \$1000").reason)
        assertTrue("can't be used" in error("*=0\nSTA #1").reason)
        assertTrue("zero page" in error("*=0\nLDA (\$1234),Y").reason)
        assertTrue("set it before" in error("*=later\nlater").reason)
        assertTrue("past \$FFFF" in error("*=\$FFFF\nNOP\nNOP").reason)
        assertTrue("mnemonic" in error("*=0\nlda = 1").reason)
        assertTrue("Nothing" in error("x=1").reason)
    }

    @Test
    fun hasEveryDocumentedMnemonic() {
        assertEquals(56, Opcodes.mnemonics.size)
        assertEquals(0xEA, Opcodes.find("NOP", AddressingMode.IMPLIED))
    }
}
