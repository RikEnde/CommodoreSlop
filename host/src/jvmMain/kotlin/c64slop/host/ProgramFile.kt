// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.Program
import java.io.File
import java.io.IOException

/** PRG program files on disk. */
object ProgramFile {
    /** @throws IOException if the file can't be read or isn't a program. */
    fun load(file: File): Program = try {
        Program.parse(file.readBytes())
    } catch (e: IllegalArgumentException) {
        throw IOException(e.message, e)
    }
}
