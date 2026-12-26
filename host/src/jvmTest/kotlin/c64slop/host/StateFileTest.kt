// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.C64Snapshot
import c64slop.c64.Disk
import c64slop.c64.VideoStandard
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StateFileTest {
    private val directory = Files.createTempDirectory("c64slop").toFile()

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun savesAndLoadsAState() {
        val file = File(directory, "game.${StateFile.EXTENSION}")
        val disk = Disk.blank("WORK", "WK")
        val snapshot = C64Snapshot(
            VideoStandard.NTSC, drive = true, byteArrayOf(1, 2, 3), disk = disk, notes = mapOf("disk.name" to "work.d64"),
        )
        // Twice: the second replaces the first.
        repeat(2) { StateFile.save(snapshot, file) }
        assertEquals(listOf(file.name), directory.list()!!.toList(), "no temporary file is left")
        val loaded = StateFile.load(file)
        assertEquals(VideoStandard.NTSC, loaded.standard)
        assertTrue(loaded.drive)
        assertContentEquals(byteArrayOf(1, 2, 3), loaded.machine)
        assertNull(loaded.tape)
        assertContentEquals(disk.toD64(), loaded.disk!!.toD64())
        assertEquals("work.d64", loaded.notes["disk.name"])
    }

    @Test
    fun refusesOtherFiles() {
        val plain = File(directory, "plain").apply { writeText("not a state") }
        assertFailsWith<IOException> { StateFile.load(plain) }
        val zipped = File(directory, "zipped")
        GZIPOutputStream(zipped.outputStream()).use { it.write("not a state either".encodeToByteArray()) }
        assertFailsWith<IOException> { StateFile.load(zipped) }
        assertFailsWith<IOException> { StateFile.load(File(directory, "missing")) }
    }

    @Test
    fun aStateFitsAMachineLikeIt() {
        val roms = testRoms()
        roms.check(drive = true)
        val state = C64Snapshot.of(roms.newMachine())
        assertFailsWith<IllegalArgumentException> { state.restoreInto(roms.newMachine(drive = false)) }
        state.restoreInto(roms.newMachine())
        val withoutDrive = Roms.load(romDirectory, drive = false)
        withoutDrive.check(drive = false)
        assertFailsWith<IOException> { withoutDrive.check(drive = true) }
    }
}
