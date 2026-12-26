// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.VideoStandard
import java.io.File
import kotlin.system.exitProcess

const val USAGE = """Usage: c64slop [options]
  --roms DIR          Directory with kernal.rom, basic.rom, chargen.rom and dos1541.rom (default: built in)
  --scale 1|2|3       Window size; 1 is 384 x 272, or 384 x 222 for NTSC (default: 2)
  --ntsc              Start as an American NTSC C64 instead of a European PAL one
  --screenshot FILE   Run without a window, save a PNG of the picture, then exit
  --disassemble A-B   Run without a window, then print the machine code from hex address
                      A to B, as in --disassemble E5CD-E5FF
  --origin ADDR       Number the listing from hex ADDR, for code that is copied there to run
  --frames N          Frames to run before the screenshot or listing, 50 a second
                      (60 for NTSC) (default: 200)
  --break ADDR        Stop at hex ADDR and open the debugger; repeat for more. Without
                      a window (with --disassemble), the run ends there instead and
                      the registers are printed before the listing
  --debug-port N      Let an editor debug .asm sources over the Debug Adapter Protocol
                      on port N of this computer; 0 picks a free one
  --tape FILE         Put a TAP cassette image in the datasette
  --disk FILE         Put a D64 disk image in the 1541, drive 8; a BASIC (.bas) or
                      assembler (.asm) source is built onto a disk first
  --run FILE          Put FILE in the drive as --disk does, then load and run its
                      program: a source's, or a D64's first. Both also take machine
                      code with its load address in hex, as in hello.bin@C000
  --no-drive          Leave out the 1541, even if dos1541.rom is there
  --prg FILE          Load a PRG program after boot, and RUN it if it is BASIC
  --state FILE        Carry on from a save state made with Machine > Save State As
  --type TEXT         Type TEXT after boot; \n starts a new line
  --joystick 0|1|2    The port the arrow keys, Space and Enter work as a joystick; 0 for none,
                      so the arrows are the cursor keys (default: 2)
  --no-sound          Run without sound
  --log-keys          Print each host key event and the C64 key it maps to"""

data class Options(
    /** Null means the ROMs built into the jar. */
    val romDirectory: File? = null,
    val scale: Int = 2,
    /** PAL or NTSC; the Machine menu can switch. */
    val standard: VideoStandard = VideoStandard.PAL,
    val screenshot: File? = null,
    /** Frames to run before the screenshot or the listing. */
    val screenshotFrames: Int = 200,
    /** Addresses to disassemble after running headless, or null. */
    val disassemble: IntRange? = null,
    /** Where the code in [disassemble] runs from, if it is copied there first; null for where it is. */
    val origin: Int? = null,
    /** Breakpoints to set before the machine starts. */
    val breakpoints: List<Int> = emptyList(),
    /** Where an editor can connect to debug programs, or null. */
    val debugPort: Int? = null,
    val logKeys: Boolean = false,
    val sound: Boolean = true,
    val tape: File? = null,
    /** A D64 image, or a program to put on a disk first: a BASIC or assembler source, or machine code (.bin@C000). */
    val disk: File? = null,
    /** A disk or program to load and run, as `--disk` with the command typed. */
    val run: File? = null,
    val drive: Boolean = true,
    val program: File? = null,
    /** A save state to carry on from. */
    val state: File? = null,
    val typeText: String? = null,
    /**
     * The port the arrow keys, Space and Enter work as a joystick, or 0 for none.
     * Port 2 by default, where most games read it.
     */
    val joystickPort: Int = 2,
) {
    /**
     * The window carries on from where C64slop was last quit, unless these
     * options set up the machine some other way.
     */
    val resumes: Boolean
        get() = state == null && tape == null && disk == null && run == null && program == null && typeText == null &&
            screenshot == null && disassemble == null && debugPort == null

    companion object {
        fun parse(args: Array<String>): Options {
            var options = Options()
            var i = 0
            fun value(): String = args.getOrNull(++i) ?: throw IllegalArgumentException("${args[i - 1]} needs a value")
            while (i < args.size) {
                options = when (val arg = args[i]) {
                    "--roms" -> options.copy(romDirectory = File(value()))
                    "--scale" -> options.copy(scale = value().toIntOrNull()?.takeIf { it in 1..3 }
                        ?: throw IllegalArgumentException("--scale must be 1, 2 or 3"))
                    "--ntsc" -> options.copy(standard = VideoStandard.NTSC)
                    "--screenshot" -> options.copy(screenshot = File(value()))
                    "--frames" -> options.copy(screenshotFrames = value().toIntOrNull()?.takeIf { it > 0 }
                        ?: throw IllegalArgumentException("--frames must be a positive number"))
                    "--disassemble" -> options.copy(disassemble = parseRange(value()))
                    "--origin" -> options.copy(origin = address(value())
                        ?: throw IllegalArgumentException("--origin needs a hex address, as in 014E"))
                    "--debug-port" -> options.copy(debugPort = value().toIntOrNull()?.takeIf { it in 0..0xFFFF }
                        ?: throw IllegalArgumentException("--debug-port must be from 0 to 65535"))
                    "--break" -> options.copy(breakpoints = options.breakpoints + (address(value())
                        ?: throw IllegalArgumentException("--break needs a hex address, as in FFD2")))
                    "--log-keys" -> options.copy(logKeys = true)
                    "--no-sound" -> options.copy(sound = false)
                    "--tape" -> options.copy(tape = File(value()))
                    "--disk" -> options.copy(disk = File(value()))
                    "--run" -> options.copy(run = File(value()))
                    "--no-drive" -> options.copy(drive = false)
                    "--prg" -> options.copy(program = File(value()))
                    "--state" -> options.copy(state = File(value()))
                    "--type" -> options.copy(typeText = value().replace("\\n", "\n"))
                    "--joystick" -> options.copy(joystickPort = value().toIntOrNull()?.takeIf { it in 0..2 }
                        ?: throw IllegalArgumentException("--joystick must be 0, 1 or 2"))
                    "--help", "-h" -> {
                        println(USAGE)
                        exitProcess(0)
                    }
                    else -> throw IllegalArgumentException("Unknown option: $arg")
                }
                i++
            }
            if (options.run != null && (options.disk != null || options.typeText != null || options.program != null)) {
                throw IllegalArgumentException("--run puts in its own disk and types its own command: no --disk, --type or --prg with it")
            }
            if (options.debugPort != null && (options.disassemble != null || options.screenshot != null)) {
                throw IllegalArgumentException("--debug-port needs the window: no --disassemble or --screenshot with it")
            }
            if (options.debugPort != null && !options.drive) {
                throw IllegalArgumentException("--debug-port puts the program on a disk: no --no-drive with it")
            }
            if (options.state != null && (options.standard != VideoStandard.PAL || options.tape != null || options.disk != null ||
                    options.run != null || options.program != null || !options.drive)
            ) {
                throw IllegalArgumentException(
                    "--state brings its own machine, tape and disk: no --ntsc, --tape, --disk, --run, --prg or --no-drive with it",
                )
            }
            if (options.state != null && (options.screenshot != null || options.disassemble != null)) {
                throw IllegalArgumentException("--state needs the window: no --screenshot or --disassemble with it")
            }
            if (options.origin != null && options.disassemble == null) {
                throw IllegalArgumentException("--origin only goes with --disassemble")
            }
            return options
        }

        /** A hex address such as `E5CD`, `$E5CD` or `0xE5CD`, or null. */
        private fun address(text: String): Int? =
            text.trim().removePrefix("$").removePrefix("0x").toIntOrNull(16)?.takeIf { it in 0..0xFFFF }

        /** `E5CD-E5FF`, or `$E5CD-$E5FF`, in hex; a single address gives one byte's worth. */
        private fun parseRange(text: String): IntRange {
            val parts = text.split("-")
            val start = address(parts[0])
            val end = if (parts.size == 2) address(parts[1]) else start.takeIf { parts.size == 1 }
            if (start == null || end == null || end < start) {
                throw IllegalArgumentException("--disassemble needs hex addresses START-END, as in E5CD-E5FF")
            }
            return start..end
        }
    }
}
