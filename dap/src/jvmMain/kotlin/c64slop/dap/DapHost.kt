// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.dap

import c64slop.debugger.DebugTarget
import java.io.File
import java.io.IOException

/** One instruction of a [DebugProgram]: [size] bytes at [address], from source [line] (from 1). */
class SourceLine(val address: Int, val size: Int, val line: Int)

/** A program built from [source], and what the build knows about it. */
class DebugProgram(
    val source: File,
    val lines: List<SourceLine>,
    /** Names for addresses in the program. */
    val labels: Map<String, Int> = emptyMap(),
    /** Other names in the source. */
    val constants: Map<String, Int> = emptyMap(),
    /** The address its code starts running from. */
    val entry: Int = lines.firstOrNull()?.address ?: 0,
) {
    private val byAddress = HashMap<Int, SourceLine>().also { map ->
        for (line in lines) for (i in 0 until line.size) map[line.address + i] = line
    }

    /** The source line of the instruction at [address], or null outside the program. */
    fun lineAt(address: Int): Int? = byAddress[address]?.line

    /** Where the code of [line] starts. A line can have several instructions; its first is where to stop. */
    fun addressOf(line: Int): Int? = lines.firstOrNull { it.line == line }?.address

    /** [line], or the next one down that has code: where a breakpoint on it goes. */
    fun lineWithCode(line: Int): Int? = lines.map { it.line }.filter { it >= line }.minOrNull()

    /** The last label at or before [address], if it is in the program. */
    fun labelBefore(address: Int): Map.Entry<String, Int>? =
        if (address !in byAddress) null else labels.entries.filter { it.value <= address }.maxByOrNull { it.value }
}

/** The emulator, as the server needs it. Its methods are called on the server's thread. */
interface DapHost {
    val target: DebugTarget

    /**
     * Builds [source] to debug, without running it.
     * @throws IOException if it can't be built; the message is shown in the editor.
     */
    fun build(source: File): DebugProgram

    /** Starts the machine afresh and runs the program built last. */
    fun run()

    /** Closes the emulator. */
    fun quit()

    /** The machine's own name for [address], such as an OS routine. */
    fun nameOf(address: Int): String? = null
}
