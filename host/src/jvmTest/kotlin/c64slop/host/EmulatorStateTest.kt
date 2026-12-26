// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.C64Machine
import c64slop.c64.C64Snapshot
import c64slop.c64.Disk
import c64slop.c64.VideoStandard
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The window's save states, through the [Emulator] running in real time: the
 * state to resume from leaves a disk in its file and reads it back from there.
 */
class EmulatorStateTest {
    private val roms = testRoms()
    private val directory = Files.createTempDirectory("c64slop").toFile()
    private val running = ArrayList<Emulator>()

    private fun emulator(): Emulator = Emulator(
        createMachine = { roms.newMachine(it) },
        soundEnabled = false,
        listener = object : Emulator.Listener {
            override fun frameReady(frameCount: Long) {}
            override fun stopped(error: Throwable) {}
        },
    ).also { running += it }

    @AfterTest
    fun cleanUp() {
        for (emulator in running) emulator.stop()
        directory.deleteRecursively()
    }

    /** Runs [block] on the emulator's thread and waits for it. */
    private fun <T> Emulator.onThread(block: (C64Machine) -> T): T {
        val result = CompletableFuture<T>()
        post { result.complete(block(it)) }
        return result.get(10, TimeUnit.SECONDS)
    }

    private fun Emulator.waitFor(what: String, seconds: Int, done: (List<String>) -> Boolean) {
        val until = System.nanoTime() + seconds * 1_000_000_000L
        while (true) {
            val screen = onThread { it.screenLines() }
            if (done(screen)) return
            check(System.nanoTime() < until) { "No $what in $seconds s:\n" + screen.joinToString("\n") }
            Thread.sleep(100)
        }
    }

    /** BASIC is back at its prompt after [command], which is still on the screen. */
    private fun finished(command: String): (List<String>) -> Boolean =
        { screen -> screen.drop(screen.indexOfLast { it.startsWith(command) }.takeIf { it >= 0 } ?: screen.size).any { it == "READY." } }

    /** Restores [snapshot], as saved and loaded again, and starts; returns the emulator and the disk files it missed. */
    private fun carryOn(snapshot: C64Snapshot): Pair<Emulator, List<String>> {
        val emulator = emulator()
        val outcome = CompletableFuture<Pair<List<String>, Exception?>>()
        val copy = C64Snapshot.parse(snapshot.toBytes())
        emulator.restore(copy, { roms.newMachine(copy.standard, copy.drive) }) { missing, error -> outcome.complete(missing to error) }
        emulator.start()
        val (missing, error) = outcome.get(10, TimeUnit.SECONDS)
        assertNull(error)
        return emulator to missing
    }

    @Test
    fun theResumeStateReadsItsDiskFromTheFile() {
        val file = File(directory, "work.d64")
        DiskFile.save(Disk.blank("WORK", "WK"), file)
        val first = emulator()
        first.insertDisk(DiskFile.load(file), file)
        first.start()
        first.type("10 PRINT 6*7\nSAVE \"PROG\",8\n", delayFrames = BOOT_FRAMES)
        first.waitFor("end of SAVE", 60, finished("SAVE"))
        first.stop()
        val snapshot = first.snapshotAfterStop(mapOf("disk.name" to "work.d64"), embedDisk = false)
        assertNull(snapshot.disk, "the disk stays in its file")
        assertEquals(file.absolutePath, snapshot.notes[Emulator.DISK_FILE_NOTE])
        assertEquals("work.d64", snapshot.notes["disk.name"])
        assertTrue("PROG" in DiskFile.load(file).toD64().toString(Charsets.ISO_8859_1), "the disk was saved to its file")

        val (second, missing) = carryOn(snapshot)
        assertEquals(emptyList(), missing)
        assertTrue(second.onThread { it.screenLines() }.any { it.startsWith("SAVE") }, "the screen is as it was")
        second.typeCommands("NEW\nLOAD\"PROG\",8\nRUN")
        second.waitFor("42", 60) { screen -> screen.any { it.trim() == "42" } }

        // Another disk under the same name since then: the DOS notices the change and reads its directory.
        val other = Disk.blank("OTHER", "OT")
        DiskFile.save(other, file)
        val (third, stillThere) = carryOn(snapshot)
        assertEquals(emptyList(), stillThere)
        third.typeCommands("LOAD\"$\",8\nLIST")
        third.waitFor("directory", 60) { screen -> screen.any { "OTHER" in it } && screen.any { "BLOCKS FREE" in it } }

        // A disk file that has gone leaves the drive empty, and says so.
        assertTrue(file.delete())
        val (fourth, gone) = carryOn(snapshot)
        assertEquals(listOf(file.absolutePath), gone)
        assertTrue(fourth.onThread { it.drive!!.disk == null })
    }

    @Test
    fun aNamedStateKeepsItsOwnDiskAndStandard() {
        val file = File(directory, "work.d64")
        DiskFile.save(Disk.blank("WORK", "WK"), file)
        val first = emulator()
        first.insertDisk(DiskFile.load(file), file)
        first.powerCycle(VideoStandard.NTSC)
        first.start()
        first.waitFor("READY.", 15) { screen -> screen.any { it == "READY." } }
        first.type("X=1234\n")
        first.waitFor("X=1234", 15, finished("X="))
        val saved = CompletableFuture<C64Snapshot>()
        first.snapshot(emptyMap(), embedDisk = true) { saved.complete(it) }
        val snapshot = saved.get(10, TimeUnit.SECONDS)
        assertNotNull(snapshot.disk)
        assertTrue(file.delete())

        val (second, missing) = carryOn(snapshot)
        assertEquals(emptyList(), missing)
        assertEquals(VideoStandard.NTSC, second.standard)
        assertEquals("WORK", second.onThread { it.drive!!.disk!!.name })
        second.type("PRINT X+1\n")
        second.waitFor("1235", 15) { screen -> screen.any { it.trim() == "1235" } }
    }

    @Test
    fun aStateThatDoesNotFitLeavesTheMachineRunning() {
        val emulator = emulator()
        emulator.start()
        val before = emulator.onThread { it }
        val outcome = CompletableFuture<Exception?>()
        val snapshot = C64Snapshot.of(roms.newMachine(drive = false))
        emulator.restore(snapshot, { roms.newMachine() }) { _, error -> outcome.complete(error) }
        assertNotNull(outcome.get(10, TimeUnit.SECONDS))
        assertTrue(emulator.onThread { it === before })
    }
}
