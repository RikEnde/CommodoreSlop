// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.Disk
import c64slop.devkit.BuildError
import c64slop.devkit.Devkit
import java.io.File
import java.io.IOException

/**
 * A disk to put in the drive, and what to type to run the program on it.
 * [built] is true for a disk built from a source, which has no image file of
 * its own to save changes to. Adapted from Elkslop's `Cassette`.
 */
class Floppy(val disk: Disk, val runCommand: String, val built: Boolean) {
    companion object {
        /**
         * [file] as a disk. A BASIC (.bas) or assembler (.asm) source is built
         * onto a disk first, and runs with `LOAD"NAME",8` and `RUN`, or
         * `LOAD"NAME",8,1` and `SYS`; anything else is read as a D64 image, and
         * runs with `LOAD"*",8,1` and `RUN`, which loads the first program on the
         * disk, as for most games.
         *
         * @throws IOException if the file can't be read, built or isn't a disk.
         */
        fun open(file: File): Floppy {
            if (file.extension.lowercase() !in Devkit.SOURCE_EXTENSIONS) {
                return Floppy(DiskFile.load(file), "LOAD\"*\",8,1\nRUN", built = false)
            }
            val program = try {
                Devkit.build(file)
            } catch (e: BuildError) {
                throw IOException(e.message, e)
            }
            return Floppy(Disk.parseD64(Devkit.disk(listOf(program))), program.file.runCommand, built = true)
        }
    }
}
