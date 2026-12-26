// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.VideoStandard
import c64slop.cpu.StepKind
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The command line, and the runs without a window it can ask for. */
class OptionsTest {
    private fun parse(vararg args: String) = Options.parse(arrayOf(*args))

    private fun refuses(vararg args: String) {
        assertFailsWith<IllegalArgumentException>(args.joinToString(" ")) { parse(*args) }
    }

    @Test
    fun parsesOptions() {
        assertEquals(VideoStandard.PAL, parse().standard)
        assertEquals(VideoStandard.NTSC, parse("--ntsc").standard)
        val options = parse("--scale", "3", "--joystick", "1", "--type", "LIST\\n", "--no-sound")
        assertEquals(3, options.scale)
        assertEquals(1, options.joystickPort)
        assertEquals("LIST\n", options.typeText)
        assertEquals(false, options.sound)
        assertEquals(2, parse().joystickPort, "the arrows are a joystick in port 2 by default")
        val disk = parse("--disk", "x.d64", "--no-drive")
        assertEquals("x.d64", disk.disk?.path)
        assertEquals(false, disk.drive)
        refuses("--scale", "4")
        refuses("--joystick")
        refuses("--disc", "x.d64")
    }

    @Test
    fun parsesTheDebugPort() {
        assertEquals(4711, parse("--debug-port", "4711").debugPort)
        assertNull(parse().debugPort)
        refuses("--debug-port", "70000")
        refuses("--debug-port", "0", "--screenshot", "x.png")
        refuses("--debug-port", "0", "--no-drive")
    }

    @Test
    fun parsesRangesAndOrigin() {
        assertEquals(0xE5CD..0xE5FF, parse("--disassemble", "E5CD-E5FF").disassemble)
        assertEquals(0xFFD2..0xFFD2, parse("--disassemble", "\$FFD2").disassemble)
        assertEquals(0x014E, parse("--disassemble", "7C66-7CA0", "--origin", "014E").origin)
        refuses("--disassemble", "FFFF-0000")
        refuses("--disassemble", "G000")
        refuses("--origin", "014E")
        refuses("--disassemble", "7C66", "--origin", "10000")
    }

    @Test
    fun optionsThatSetUpTheMachineStartAfresh() {
        assertTrue(parse().resumes)
        assertTrue(parse("--ntsc", "--scale", "2").resumes)
        assertFalse(parse("--tape", "x.tap").resumes)
        assertFalse(parse("--disk", "x.d64").resumes)
        assertFalse(parse("--run", "x.bas").resumes)
        assertFalse(parse("--prg", "x.prg").resumes)
        assertFalse(parse("--type", "RUN").resumes)
        assertFalse(parse("--screenshot", "x.png").resumes)
        assertFalse(parse("--debug-port", "0").resumes)
        val state = parse("--state", "game.c64state")
        assertFalse(state.resumes)
        assertEquals(File("game.c64state"), state.state)
        refuses("--state", "game.c64state", "--ntsc")
        refuses("--state", "game.c64state", "--disk", "x.d64")
        refuses("--state", "game.c64state", "--no-drive")
        refuses("--state", "game.c64state", "--screenshot", "x.png")
    }

    @Test
    fun disassemblesTheKernal() {
        val roms = testRoms()
        val machine = runHeadless(roms, Options(screenshotFrames = 1)).machine
        // CHROUT, in the KERNAL's jump table, goes through the vector at $0326.
        assertEquals("FFD2  6C 26 03  JMP (\$0326)", disassemble(machine, 0xFFD2..0xFFD2))
    }

    @Test
    fun parsesBreakpoints() {
        assertEquals(listOf(0xFFD2, 0xC000), parse("--break", "FFD2", "--break", "\$C000").breakpoints)
        assertEquals(emptyList(), parse().breakpoints)
        refuses("--break", "CHROUT")
    }

    @Test
    fun stopsAtABreakpoint() {
        val roms = testRoms()
        // The IRQ handler, from the KERNAL's vector at $FFFE. CIA 1's 60 Hz timer interrupts
        // reach it once the KERNAL has tested RAM and enabled them, after about 2.5 s.
        val handler = (roms.kernal[0x1FFE].toInt() and 0xFF) or ((roms.kernal[0x1FFF].toInt() and 0xFF) shl 8)
        val run = runHeadless(roms, Options(screenshotFrames = BOOT_FRAMES + 100, breakpoints = listOf(handler)))
        assertEquals(handler, run.breakpoint)
        assertEquals(handler, run.machine.cpu.programCounter)
        assertEquals(StepKind.IRQ, run.machine.cpu.lastStep)
    }

    @Test
    fun saysWhenNoBreakpointWasReached() {
        val roms = testRoms()
        val run = runHeadless(roms, Options(screenshotFrames = 2, breakpoints = listOf(0xC000)))
        assertNull(run.breakpoint)
    }
}
