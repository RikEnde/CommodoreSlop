// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import java.io.File

/** The directory the running jar is in; in the packaged app, C64slop.app/Contents/app. */
fun jarDirectory(): File? =
    runCatching { File(Roms::class.java.protectionDomain.codeSource.location.toURI()).parentFile }.getOrNull()

/** [name] in the current directory if it is there, else [name] beside the jar, where the packaged app keeps its media. */
private fun mediaDirectory(name: String): File {
    val here = File(name)
    if (here.isDirectory) return here.absoluteFile
    val beside = jarDirectory()?.let { File(it, name) }
    return if (beside?.isDirectory == true) beside else here.absoluteFile
}

/** Where Insert Tape starts browsing. */
fun defaultTapeDirectory(): File = mediaDirectory("tapes")

/** Where Insert Disk starts browsing. */
fun defaultDiskDirectory(): File = mediaDirectory("disks")

/** Where Load Program starts browsing. */
fun defaultProgramDirectory(): File = mediaDirectory("programs")

/** Where Save State As and Load State start: ~/Documents, or home. */
fun defaultStateDirectory(): File {
    val home = File(System.getProperty("user.home"))
    return File(home, "Documents").takeIf { it.isDirectory } ?: home
}

/** Where Save As starts: [directory], unless it is inside the app; then ~/Documents, or home. */
fun saveDirectory(directory: File): File = if (isBundled(directory)) defaultStateDirectory() else directory

/**
 * True if [file] is inside the jar's directory, which only holds media in the
 * packaged app. Writing there would change the signed bundle (macOS then calls
 * the app damaged), and fails anyway in /Applications, so such disks are
 * inserted without a backing file.
 */
fun isBundled(file: File): Boolean {
    val app = jarDirectory()?.canonicalFile ?: return false
    return generateSequence(file.canonicalFile) { it.parentFile }.any { it == app }
}
