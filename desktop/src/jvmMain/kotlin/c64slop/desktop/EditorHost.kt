// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.C64Labels
import c64slop.c64.Disk
import c64slop.dap.DapHost
import c64slop.dap.DebugProgram
import c64slop.dap.SourceLine
import c64slop.debugger.DebugTarget
import c64slop.devkit.BuildError
import c64slop.devkit.Devkit
import c64slop.devkit.Program
import java.io.File
import java.io.IOException
import c64slop.c64.Program as Prg

/**
 * Lets an editor debug assembler sources on [emulator], for `--debug-port`.
 * It builds them with the devkit and runs them as `--run` does, with the
 * program on a disk in the drive. To save the 1541's ten seconds or so, the
 * program goes straight into memory, as `LOAD"NAME",8,1` would put it, and
 * `SYS` starts it. Adapted from Elkslop's `EditorHost`, which loads from tape.
 *
 * @param inserted called with each source whose disk goes in the drive.
 */
class EditorHost(
    private val emulator: Emulator,
    private val inserted: (File) -> Unit = {},
    private val close: () -> Unit = {},
) : DapHost {
    private var built: Pair<File, Program>? = null

    override val target: DebugTarget get() = emulator.debugTarget

    override fun build(source: File): DebugProgram {
        if (!source.extension.equals("asm", ignoreCase = true)) {
            throw IOException("Only assembler sources (.asm) can be debugged, not ${source.name}")
        }
        val program = try {
            Devkit.build(source)
        } catch (e: BuildError) {
            throw IOException(e.message, e)
        }
        built = source to program
        val assembly = program.assembly!!
        return DebugProgram(
            source,
            assembly.lines.map { SourceLine(it.address, it.size, it.line) },
            labels = assembly.symbols.filterKeys { it in assembly.labels },
            constants = assembly.symbols.filterKeys { it !in assembly.labels },
            entry = program.file.exec,
        )
    }

    override fun run() {
        val (source, program) = built ?: return
        val file = program.file
        emulator.powerCycle()
        emulator.insertDisk(Disk.parseD64(Devkit.disk(listOf(program))), null)
        emulator.loadProgram(Prg(file.load, file.data), run = false, delayFrames = BOOT_FRAMES)
        emulator.type("SYS${file.exec}\n")
        inserted(source)
    }

    override fun quit() = close()

    override fun nameOf(address: Int): String? = C64Labels.forAddress(address)
}
