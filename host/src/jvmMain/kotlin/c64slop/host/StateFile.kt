// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.C64Snapshot
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Save states on disk: a [C64Snapshot], gzipped. The one C64slop saves
 * on quitting and resumes from is [resumeFile]; others are named by the user.
 * Adapted from Elkslop's `StateFile`.
 */
object StateFile {
    const val EXTENSION = "c64state"

    /** The largest file read: a machine with a disk and a long tape fits easily. */
    private const val MAX_BYTES = 64L shl 20

    /**
     * Where the state to resume from is kept: the usual place for an app's
     * own files on each system.
     */
    fun resumeFile(): File {
        val home = File(System.getProperty("user.home"))
        val os = System.getProperty("os.name").lowercase()
        val directory = when {
            os.startsWith("mac") -> File(home, "Library/Application Support/C64slop")
            os.startsWith("windows") -> File(System.getenv("APPDATA")?.let(::File) ?: home, "C64slop")
            else -> File(System.getenv("XDG_STATE_HOME")?.let(::File) ?: File(home, ".local/state"), "c64slop")
        }
        return File(directory, "resume.$EXTENSION")
    }

    /** @throws IOException if it can't be read or isn't a save state this version can resume. */
    fun load(file: File): C64Snapshot {
        if (file.length() > MAX_BYTES) throw IOException("${file.name} is too big for a save state")
        val bytes = try {
            GZIPInputStream(file.inputStream()).use { it.readBytes() }
        } catch (e: java.util.zip.ZipException) {
            throw IOException("${file.name} is not a C64slop save state", e)
        }
        return try {
            C64Snapshot.parse(bytes)
        } catch (e: IllegalArgumentException) {
            throw IOException(e.message, e)
        }
    }

    /** Writes [snapshot] to [file], replacing the file only once it is all written. */
    fun save(snapshot: C64Snapshot, file: File) {
        val target = file.absoluteFile
        target.parentFile?.mkdirs()
        val temporary = File(target.parentFile, ".${target.name}.tmp")
        GZIPOutputStream(temporary.outputStream()).use { it.write(snapshot.toBytes()) }
        Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
