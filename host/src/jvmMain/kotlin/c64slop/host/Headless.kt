// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.C64Machine
import c64slop.c64.Typist
import c64slop.c64.load
import c64slop.cpu.Debugger
import c64slop.cpu.Disassembler

/** Frames to wait after power-on before typing: the KERNAL needs about 2.5 s to test RAM and show READY. */
const val BOOT_FRAMES = 150

/** The machine after [runHeadless], and the breakpoint it stopped at, if it did. */
class HeadlessRun(val machine: C64Machine, val breakpoint: Int?)

/**
 * Builds a machine for [Options.standard] and runs [Options.screenshotFrames]
 * frames (50ths of a second, or 60ths for NTSC) as fast as possible, with the
 * tape, disk, program and text from [options]. A tape plays only if the text
 * starts it, with PLAY down. A source given as the disk is built onto one
 * first; with [Options.run], the commands that load and run it are typed. Disk
 * changes are not saved.
 *
 * With [Options.breakpoints], the run ends as soon as the CPU is about to
 * execute one of them; the frame count is then the most it runs.
 */
fun runHeadless(roms: Roms, options: Options): HeadlessRun {
    val machine = roms.newMachine(options.standard)
    options.tape?.let {
        machine.datasette.tape = TapeFile.load(it)
        machine.datasette.playDown = true
    }
    val floppy = (options.run ?: options.disk)?.let { Floppy.open(it) }
    floppy?.let { machine.drive?.disk = it.disk }
    val typist = Typist()
    if (options.run != null) typist.enqueueCommands(floppy!!.runCommand, delayFrames = BOOT_FRAMES)
    options.program?.let { programFile ->
        val program = ProgramFile.load(programFile)
        typist.enqueueAction(BOOT_FRAMES) { it.load(program) }
        if (program.isBasic) typist.enqueue("RUN\n")
    }
    options.typeText?.let { typist.enqueue(it, delayFrames = BOOT_FRAMES) }
    val debugger = Debugger(machine.bus::peek)
    for (address in options.breakpoints) debugger.setBreakpoint(address)
    val cpu = machine.cpu
    repeat(options.screenshotFrames) {
        typist.onFrame(machine)
        val frame = Frame(machine.clock.cycles, machine.vic.frames)
        val finished = Emulator.runFrame(machine, frame, { debugger.active && debugger.shouldStop(cpu) })
        if (!finished) return HeadlessRun(machine, cpu.programCounter)
    }
    return HeadlessRun(machine, null)
}

/**
 * A listing of [range] as the CPU sees memory after [runHeadless]: RAM, ROM or
 * I/O, as the banking is then. Reading for it changes nothing. The listing
 * numbers the code from [origin], where it will run once copied.
 */
fun disassemble(machine: C64Machine, range: IntRange, origin: Int = range.first): String =
    Disassembler(machine.bus::peek).listing(range.first, range.last, origin)
