// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.Tape
import c64slop.c64.VideoStandard
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaFilesTest {
    private val dir = File("build/test-media")

    @Test
    fun savesTapAndLoadsItBack() {
        val tape = Tape.blank()
        val pulses = (0 until 500).map { if (it % 7 == 0) 512 else 368 } + 100_000
        pulses.forEach(tape::writePulse)
        val file = File(dir, "test.tap")
        TapeFile.save(tape.toTap(), file)
        assertEquals("C64-TAPE-RAW", file.readBytes().copyOf(12).decodeToString())
        val loaded = TapeFile.load(file)
        assertEquals(pulses, (0 until loaded.length).map { loaded[it] })
        assertFailsWith<IOException> { TapeFile.load(File(dir, "bad.tap").apply { writeText("not a tape") }) }
    }

    @Test
    fun shippedTapeIsIntact() {
        val file = File("../tapes/trex64.tap")
        if (!file.isFile) return println("Skipping: no ${file.absolutePath}")
        val tape = TapeFile.load(file)
        assertEquals(857_795, tape.length)
        // KERNAL tapes start with a leader of short pulses, 0x30 units of 8 cycles.
        assertTrue((0 until 1000).all { tape[it] in 0x28 * 8..0x38 * 8 }, "leader")
    }

    @Test
    fun loadsPrgFiles() {
        dir.mkdirs()
        val file = File(dir, "test.prg").apply { writeBytes(byteArrayOf(0x00, 0xC0.toByte(), 0x60)) }
        val program = ProgramFile.load(file)
        assertEquals(0xC000, program.loadAddress)
        assertEquals(1, program.data.size)
        assertFailsWith<IOException> { ProgramFile.load(File(dir, "short.prg").apply { writeBytes(byteArrayOf(1)) }) }
    }

    @Test
    fun screenshotShowsTheBootScreen() {
        val roms = testRoms() ?: return
        val file = File(dir, "boot.png")
        saveScreenshot(roms, Options(screenshotFrames = 150), file)
        val image = ImageIO.read(file)
        assertEquals(384, image.width)
        assertEquals(272, image.height)
        // Light blue border, blue background: palette entries 14 and 6.
        val border = image.getRGB(4, 4) and 0xFFFFFF
        val background = image.getRGB(192, 200) and 0xFFFFFF
        assertTrue(border != background, "border %06X, background %06X".format(border, background))
    }

    @Test
    fun ntscScreenshotIsShorter() {
        val roms = testRoms() ?: return
        val file = File(dir, "boot-ntsc.png")
        saveScreenshot(roms, Options(screenshotFrames = 180, standard = VideoStandard.NTSC), file)
        val image = ImageIO.read(file)
        assertEquals(384, image.width)
        assertEquals(222, image.height)
        val border = image.getRGB(4, 4) and 0xFFFFFF
        val background = image.getRGB(192, 110) and 0xFFFFFF
        assertTrue(border != background, "border %06X, background %06X".format(border, background))
    }

    @Test
    fun parsesOptions() {
        assertEquals(VideoStandard.PAL, Options.parse(arrayOf()).standard)
        assertEquals(VideoStandard.NTSC, Options.parse(arrayOf("--ntsc")).standard)
        assertEquals(4711, Options.parse(arrayOf("--debug-port", "4711")).debugPort)
        assertNull(Options.parse(arrayOf()).debugPort)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--debug-port", "70000")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--debug-port", "0", "--screenshot", "x.png")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--debug-port", "0", "--no-drive")) }
        val options = Options.parse(arrayOf("--scale", "3", "--joystick", "2", "--type", "LIST\\n", "--no-sound"))
        assertEquals(3, options.scale)
        assertEquals(2, options.joystickPort)
        assertEquals("LIST\n", options.typeText)
        assertEquals(false, options.sound)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--scale", "4")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--joystick")) }
        assertEquals(2, Options.parse(arrayOf()).joystickPort, "the arrows are a joystick in port 2 by default")
        assertEquals(0, Options.parse(arrayOf("--joystick", "0")).joystickPort)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--disc", "x.d64")) }
        val disk = Options.parse(arrayOf("--disk", "x.d64", "--no-drive"))
        assertEquals("x.d64", disk.disk?.path)
        assertEquals(false, disk.drive)
        assertEquals(0xE5CD..0xE5FF, Options.parse(arrayOf("--disassemble", "E5CD-E5FF")).disassemble)
        assertEquals(0xFFD2..0xFFD2, Options.parse(arrayOf("--disassemble", "\$FFD2")).disassemble)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--disassemble", "FFFF-0000")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--disassemble", "G000")) }
        assertEquals(0x014E, Options.parse(arrayOf("--disassemble", "7C66-7CA0", "--origin", "014E")).origin)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--origin", "014E")) }
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--disassemble", "7C66", "--origin", "10000")) }
    }

    @Test
    fun disassemblesTheKernal() {
        val roms = testRoms() ?: return
        val machine = runHeadless(roms, Options(screenshotFrames = 1)).machine
        // CHROUT, in the KERNAL's jump table, goes through the vector at $0326.
        assertEquals("FFD2  6C 26 03  JMP (\$0326)", disassemble(machine, 0xFFD2..0xFFD2))
    }

    @Test
    fun parsesBreakpoints() {
        assertEquals(listOf(0xFFD2, 0xC000), Options.parse(arrayOf("--break", "FFD2", "--break", "\$C000")).breakpoints)
        assertFailsWith<IllegalArgumentException> { Options.parse(arrayOf("--break", "CHROUT")) }
        assertEquals(emptyList(), Options.parse(arrayOf()).breakpoints)
    }

    @Test
    fun stopsAtABreakpoint() {
        val roms = testRoms() ?: return
        // The IRQ handler, from the KERNAL's vector at $FFFE. CIA 1's 60 Hz timer interrupts
        // reach it once the KERNAL has tested RAM and enabled them, after about 2.5 s.
        val handler = (roms.kernal[0x1FFE].toInt() and 0xFF) or ((roms.kernal[0x1FFF].toInt() and 0xFF) shl 8)
        val run = runHeadless(roms, Options(screenshotFrames = BOOT_FRAMES + 100, breakpoints = listOf(handler)))
        assertEquals(handler, run.breakpoint)
        assertEquals(handler, run.machine.cpu.programCounter)
        assertEquals(c64slop.cpu.StepKind.IRQ, run.machine.cpu.lastStep)
    }

    @Test
    fun saysWhenNoBreakpointWasReached() {
        val roms = testRoms() ?: return
        val run = runHeadless(roms, Options(screenshotFrames = 2, breakpoints = listOf(0xC000)))
        assertNull(run.breakpoint)
    }
}
