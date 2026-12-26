// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.Tape
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MediaFilesTest {
    private val directory = Files.createTempDirectory("c64slop").toFile()

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun savesTapAndLoadsItBack() {
        val tape = Tape.blank()
        val pulses = (0 until 500).map { if (it % 7 == 0) 512 else 368 } + 100_000
        pulses.forEach(tape::writePulse)
        val file = File(directory, "test.tap")
        TapeFile.save(tape.toTap(), file)
        assertEquals("C64-TAPE-RAW", file.readBytes().copyOf(12).decodeToString())
        val loaded = TapeFile.load(file)
        assertEquals(pulses, (0 until loaded.length).map { loaded[it] })
        assertFailsWith<IOException> { TapeFile.load(File(directory, "bad.tap").apply { writeText("not a tape") }) }
    }

    @Test
    fun loadsARealTape() {
        val tape = TapeFile.load(File("../tapes/trex64.tap"))
        assertEquals(857_795, tape.length)
        // KERNAL tapes start with a leader of short pulses, 0x30 units of 8 cycles.
        assertTrue((0 until 1000).all { tape[it] in 0x28 * 8..0x38 * 8 }, "leader")
    }

    @Test
    fun loadsPrgFiles() {
        val file = File(directory, "test.prg").apply { writeBytes(byteArrayOf(0x00, 0xC0.toByte(), 0x60)) }
        val program = ProgramFile.load(file)
        assertEquals(0xC000, program.loadAddress)
        assertEquals(1, program.data.size)
        assertFailsWith<IOException> { ProgramFile.load(File(directory, "short.prg").apply { writeBytes(byteArrayOf(1)) }) }
    }
}
