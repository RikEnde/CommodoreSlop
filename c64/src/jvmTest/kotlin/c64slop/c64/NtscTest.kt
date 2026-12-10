// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An NTSC machine, with the real ROMs: the 6567R8's timing, the faster clock
 * and the 60 Hz mains. The tests skip, with a message, if the ROMs are missing.
 */
class NtscTest {
    private val palette = VicII.PALETTE

    private fun withBootedNtsc(block: (C64Machine) -> Unit) {
        val machine = newMachine(standard = VideoStandard.NTSC) ?: return
        machine.runForSeconds(3.0)
        block(machine)
    }

    @Test
    fun framesAre65CyclesBy263Lines() {
        assertEquals(65 * 263, VideoStandard.NTSC.cyclesPerFrame)
        assertEquals(59.83, VideoStandard.NTSC.framesPerSecond, 0.01)
        assertEquals(50.12, VideoStandard.PAL.framesPerSecond, 0.01)
    }

    @Test
    fun xCoordinatesRepeat184To18B() {
        val vic = VicII(ByteArray(0x10000), ByteArray(0x1000), ByteArray(0x400), VideoStandard.NTSC) { 0 }
        assertEquals(0x19C, vic.xCoordinate(0))
        assertEquals(0, vic.xCoordinate(100))
        assertEquals(0x184, vic.xCoordinate(488))
        assertEquals(0x184, vic.xCoordinate(496))
        assertEquals(0x19B, vic.xCoordinate(VicII.WIDTH - 1))
        val pal = VicII(ByteArray(0x10000), ByteArray(0x1000), ByteArray(0x400), VideoStandard.PAL) { 0 }
        assertEquals(0x194, pal.xCoordinate(0))
        assertEquals(0x193, pal.xCoordinate(63 * 8 - 1))
    }

    @Test
    fun bootsToReadyAndTheKernalSeesNtsc() = withBootedNtsc { machine ->
        val screen = machine.screenLines()
        assertEquals("READY.", screen[5], screen.joinToString("\n"))
        // The KERNAL's PAL/NTSC flag: its raster interrupt for line 311 never came.
        assertEquals(0, machine.ram[0x02A6].toInt())
        withBootedMachine { pal -> assertEquals(1, pal.ram[0x02A6].toInt()) }
    }

    @Test
    fun framesArriveAt60Hz() = withBootedNtsc { machine ->
        val before = machine.vic.frames
        machine.runForSeconds(1.0)
        assertEquals(59.83, (machine.vic.frames - before).toDouble(), 1.0)
        assertTrue(machine.vic.raster < 263)
    }

    @Test
    fun theJiffyClockStillCounts60ths() = withBootedNtsc { machine ->
        fun jiffies() = (0..2).fold(0) { acc, i -> (acc shl 8) or (machine.ram[0xA0 + i].toInt() and 0xFF) }
        val before = jiffies()
        machine.runForSeconds(1.0)
        assertEquals(60.0, (jiffies() - before).toDouble(), 1.0)
    }

    @Test
    fun timeOfDayCountsSecondsFrom60HzMains() = withBootedNtsc { machine ->
        // Writing the hours stops the clock, writing the tenths starts it again.
        machine.type("POKE 56331,0:POKE 56330,0:POKE 56329,0:POKE 56328,0\n")
        machine.runForSeconds(2.0)
        val seconds = machine.bus.read(0xDC09)
        machine.bus.read(0xDC08)
        assertTrue(seconds in 2..3, "TOD seconds $seconds")
    }

    @Test
    fun spritesShowWhereTheirCoordinatesSay() = withBootedNtsc { machine ->
        // Sprite 0 at the display window's top left; sprite 1 at X 320, Y 100.
        machine.type(
            "FOR I=0 TO 62:POKE 832+I,255:NEXT\n" +
                "POKE 2040,13:POKE 2041,13:POKE 53248,24:POKE 53249,50\n" +
                "POKE 53250,64:POKE 53264,2:POKE 53251,100\n" +
                "POKE 53287,7:POKE 53288,5:POKE 53269,3\n",
        )
        machine.frames(2)
        machine.savePicture(File("build/test-frames/ntsc-sprites.png"))
        assertEquals(palette[7], machine.pixel(124, 51), "sprite 0's top left at the display window's")
        assertEquals(palette[7], machine.pixel(124 + 23, 51 + 20), "24 by 21 pixels")
        assertTrue(machine.pixel(124 + 24, 51 + 10) != palette[7], "and no wider")
        assertEquals(palette[5], machine.pixel(420, 111), "sprite 1 starts at X 320")
        assertEquals(palette[5], machine.pixel(443, 111), "24 pixels wide")
        assertTrue(machine.pixel(419, 111) != palette[5])
    }
}
