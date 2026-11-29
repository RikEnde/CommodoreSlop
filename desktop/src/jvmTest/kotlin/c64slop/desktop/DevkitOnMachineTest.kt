// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.devkit.Assembler
import c64slop.devkit.BasicTokeniser
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * The devkit against the real machine: what it builds must be what the C64's
 * own BASIC makes, and its disks must load and run on the 1541.
 */
class DevkitOnMachineTest {
    private fun source(extension: String, text: String): File =
        File.createTempFile("devkit", ".$extension").apply {
            deleteOnExit()
            writeText(text)
        }

    @Test
    fun tokenisesExactlyAsBasicDoesWhenTheLinesAreTyped() {
        val roms = testRoms() ?: return
        // Lines that exercise the tokeniser's rules; BASIC stores them as typed.
        // Each stays under 80 characters, the longest line the screen editor takes.
        val program = listOf(
            "10 REM TOKENISER: PRINT GOTO 20",
            "20 PRINT\"PRINT\";TAB(3);X%:?\"Q\"",
            "30 IF A=1 THEN 40",
            "40 ON B GOTO 10,20 , 30",
            "50 SCORE=1.5E3:TOTAL=FRE(0)",
            "60 DATA PRINT,\"GOTO\",10:PRINT",
            "70 FORI=1TO10STEP2:NEXT",
            "80 A$=LEFT$(B$,2)+CHR$(65)+MID$(C$,1)",
            "90 PRINT#1,\"X\":INPUT#1,A:GET#1,K$",
            "100   GET K$ : IF K$=\"\" THEN 100",
            "110 X=π*2^3:Y=-X/4",
            "120 print \"lower case £←↑[]\" ; peek(53280)",
            "130 POKE 53280,0:SYS 64738:WAIT 1,2",
            "140 GO TO 10",
        )
        val text = program.joinToString("\n", postfix = "\n")
        // About 4 frames a key, 5 with SHIFT, and 10 more for each RETURN.
        val frames = BOOT_FRAMES + text.length * 6 + program.size * 20
        val machine = runHeadless(roms, Options(screenshotFrames = frames, typeText = text)).machine
        val expected = BasicTokeniser.tokenise(program.joinToString("\n"))
        val stored = machine.ram.copyOfRange(BasicTokeniser.BASIC_START, BasicTokeniser.BASIC_START + expected.size)
        assertContentEquals(expected.toList(), stored.toList())
    }

    @Test
    fun runsABasicProgramBuiltFromSource() {
        val roms = testRoms() ?: return
        val file = source("bas", "A = 6 * 7\nPOKE 251, A\nGOSUB 100\nEND\n100 POKE 252, ASC(\"Z\")\nRETURN\n")
        val machine = runHeadless(roms, Options(screenshotFrames = 700, run = file)).machine
        assertEquals(42, machine.bus.peek(0xFB))
        assertEquals('Z'.code, machine.bus.peek(0xFC))
    }

    @Test
    fun runsMachineCodeBuiltFromSource() {
        val roms = testRoms() ?: return
        val text = """
            chrout = ${'$'}FFD2
            * = ${'$'}C000
            start   LDA #'*'
                    JSR chrout
                    LDX #0
            loop    LDA bytes,X
                    STA ${'$'}FB,X
                    INX
                    CPX #3
                    BNE loop
                    RTS
            bytes   .byte 1, 2, 3
        """.trimIndent()
        val file = source("asm", text)
        val command = Floppy.open(file).runCommand
        assertEquals("LOAD\"${file.nameWithoutExtension.uppercase().take(16)}\",8,1\nSYS49152", command)
        val machine = runHeadless(roms, Options(screenshotFrames = 800, run = file)).machine
        assertEquals(listOf(1, 2, 3), (0xFB..0xFD).map { machine.bus.peek(it) })
        val code = Assembler.assemble(text).code
        assertContentEquals(code.toList(), machine.ram.copyOfRange(0xC000, 0xC000 + code.size).toList())
        // The code returned to BASIC, whose editor waits for a key again, with the cursor on.
        assertEquals(0, machine.ram[0xCC].toInt())
    }

    @Test
    fun loadsTheProgramsThatComeWithIt() {
        for (name in listOf("hello.bas", "greeting.asm")) {
            val floppy = Floppy.open(File("../programs/$name"))
            assertEquals(if (name.endsWith(".bas")) "LOAD\"HELLO\",8\nRUN" else "LOAD\"GREETING\",8,1\nSYS49152", floppy.runCommand)
            assertEquals(true, floppy.built)
        }
    }

    @Test
    fun runGoesAloneAndReportsBadSources() {
        val file = source("bas", "PRINT\n")
        assertEquals(file, Options.parse(arrayOf("--run", file.path)).run)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--run", file.path, "--type", "X")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--run", file.path, "--disk", file.path)) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--run", file.path, "--prg", file.path)) }
        assertNull(Options.parse(arrayOf()).run)
        val broken = source("asm", "*=\$C000\nLDA nowhere\n")
        val error = assertFailsWith<IOException> { Floppy.open(broken) }
        assertEquals("${broken.path}:2: No such label or constant: nowhere", error.message)
    }
}
