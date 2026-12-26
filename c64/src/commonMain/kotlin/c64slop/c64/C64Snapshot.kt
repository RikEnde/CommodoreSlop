// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

import c64slop.cpu.StateReader
import c64slop.cpu.StateWriter

/**
 * Everything needed to carry on later where a C64 left off: its video
 * [standard], whether it has a 1541 ([drive]), its [machine] state
 * ([C64Machine.saveState]), and the tape and disk in it. The ROMs are not
 * included, since every copy of the emulator has them.
 *
 * A host that saves a disk to a file can leave it out ([disk] null) and
 * read the file again, so a disk changed outside the emulator isn't
 * overwritten by an older copy. [notes] are the host's, such as the files
 * the media came from.
 */
class C64Snapshot(
    val standard: VideoStandard,
    val drive: Boolean,
    val machine: ByteArray,
    val tape: Tape? = null,
    val disk: Disk? = null,
    val notes: Map<String, String> = emptyMap(),
) {
    fun toBytes(): ByteArray {
        val out = StateWriter()
        for (c in MAGIC) out.byte(c.code)
        out.int(VERSION)
        out.string(standard.name)
        out.boolean(drive)
        out.bytes(machine)
        out.boolean(tape != null)
        tape?.saveState(out)
        out.boolean(disk != null)
        disk?.saveState(out)
        out.int(notes.size)
        for ((key, value) in notes) {
            out.string(key)
            out.string(value)
        }
        return out.toByteArray()
    }

    /** Puts the state into [target], a fresh machine like the one saved, with the tape and disk already in. */
    fun restoreInto(target: C64Machine) = target.restoreState(machine)

    companion object {
        private const val MAGIC = "C64STATE"

        /** Changes whenever the layout of any part does; older states are then not read. */
        const val VERSION = 1

        /** Takes [machine]'s state and puts it with its tape, [disk] and [notes]. */
        fun of(machine: C64Machine, disk: Disk? = machine.drive?.disk, notes: Map<String, String> = emptyMap()) =
            C64Snapshot(machine.standard, machine.drive != null, machine.saveState(), machine.datasette.tape, disk, notes)

        /**
         * Reads what [toBytes] wrote.
         * @throws IllegalArgumentException if it isn't a snapshot, is from another version, or is damaged.
         */
        fun parse(bytes: ByteArray): C64Snapshot {
            val input = StateReader(bytes)
            require(bytes.size > MAGIC.length && MAGIC.all { input.byte() == it.code }) { "Not a C64slop save state" }
            val version = input.int()
            require(version == VERSION) { "The save state is from another version of C64slop ($version, not $VERSION)" }
            val name = input.string()
            val standard = VideoStandard.entries.find { it.name == name } ?: throw IllegalArgumentException("The save state is damaged")
            val drive = input.boolean()
            val machine = input.bytes()
            val tape = if (input.boolean()) Tape.restoreState(input) else null
            val disk = if (input.boolean()) Disk.restoreState(input) else null
            val notes = LinkedHashMap<String, String>()
            repeat(input.int(0..1000)) { notes[input.string()] = input.string() }
            require(input.atEnd) { "The save state is damaged" }
            return C64Snapshot(standard, drive, machine, tape, disk, notes)
        }
    }
}
