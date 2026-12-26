// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.C64Machine
import c64slop.c64.VideoStandard
import java.io.File
import java.io.IOException

/**
 * The ROMs (© Commodore): the KERNAL, BASIC V2 and the character generator,
 * and the 1541's DOS, which gives the machine a disk drive if present. The
 * build copies roms/kernal.rom, roms/basic.rom, roms/chargen.rom and
 * roms/dos1541.rom into the jar, so it runs from anywhere; --roms DIR reads
 * them from a directory instead.
 */
class Roms(val kernal: ByteArray, val basic: ByteArray, val chargen: ByteArray, val dos: ByteArray?) {
    /** A C64 just switched on, with its 1541 if [drive] is set, which needs [dos]. */
    fun newMachine(standard: VideoStandard = VideoStandard.PAL, drive: Boolean = dos != null): C64Machine {
        require(!drive || dos != null) { "The 1541 needs $DOS" }
        return C64Machine(kernal, basic, chargen, dos.takeIf { drive }, standard)
    }

    /** @throws IOException if these ROMs can't make a machine with a 1541 and [drive] asks for one, as a save state can. */
    fun check(drive: Boolean) {
        if (drive && dos == null) {
            throw IOException("It needs the 1541: put $DOS with the other ROMs, and don't pass --no-drive.")
        }
    }

    companion object {
        const val DOS = "dos1541.rom"
        private const val RESOURCES = "/c64slop/roms/"

        /** Each ROM and its size: 8 KiB for the KERNAL and BASIC, 4 KiB for the characters, 16 KiB for the DOS. */
        private val SIZES = mapOf("kernal.rom" to 0x2000, "basic.rom" to 0x2000, "chargen.rom" to 0x1000, DOS to 0x4000)

        /**
         * Loads the ROMs from [directory], or the built-in ones if it is null.
         * Without [drive], or without dos1541.rom, there is no disk drive.
         */
        fun load(directory: File?, drive: Boolean = true): Roms {
            fun builtIn(name: String) = Roms::class.java.getResourceAsStream(RESOURCES + name)
            val hasDos = if (directory == null) builtIn(DOS)?.use { true } == true else File(directory, DOS).isFile
            fun read(name: String): ByteArray {
                val (where, bytes) = if (directory == null) {
                    val stream = builtIn(name) ?: throw IOException("The built-in $name is missing from the jar")
                    "Built-in $name" to stream.use { it.readBytes() }
                } else {
                    val file = File(directory, name)
                    if (!file.isFile) throw IOException("Missing ${file.absolutePath}")
                    file.absolutePath to file.readBytes()
                }
                val size = SIZES.getValue(name)
                if (bytes.size != size) throw IOException("$where must be ${size / 1024} KiB, was ${bytes.size} bytes")
                return bytes
            }
            return Roms(read("kernal.rom"), read("basic.rom"), read("chargen.rom"), if (drive && hasDos) read(DOS) else null)
        }
    }
}
