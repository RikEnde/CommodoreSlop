// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A machine carried on from a save state runs exactly as the one it was saved
 * from: after running both on, every chip and all the RAM match.
 */
class SaveStateTest {
    /** A fresh machine like the one [snapshot] is of, carried on from it, as a host would. */
    private fun restored(snapshot: C64Snapshot): C64Machine {
        val copy = newMachine(snapshot.drive, snapshot.standard)
        copy.datasette.tape = snapshot.tape
        copy.drive?.disk = snapshot.disk
        snapshot.restoreInto(copy)
        return copy
    }

    /** Through bytes and back, so nothing is shared with the original. */
    private fun C64Snapshot.copied() = C64Snapshot.parse(toBytes())

    private fun assertInStep(original: C64Machine, copy: C64Machine, what: String) {
        assertEquals(original.clock.cycles, copy.clock.cycles, what)
        assertEquals(original.cpu.state(), copy.cpu.state(), what)
        assertContentEquals(original.saveState(), copy.saveState(), what)
        assertContentEquals(original.vic.pixels, copy.vic.pixels, what)
    }

    private fun C64Machine.waitFor(what: String, seconds: Int, done: () -> Boolean) {
        val limit = clock.cycles + seconds.toLong() * standard.cyclesPerSecond
        while (!done()) {
            check(clock.cycles < limit) { "No $what after $seconds s:\n" + screenLines().joinToString("\n") }
            step()
        }
    }

    @Test
    fun carriesOnInStepWithSpritesSoundAndTimersRunning() {
        for (standard in VideoStandard.entries) {
            val original = newMachine(standard = standard)
            original.runForSeconds(3.0)
            original.type(
                "FOR I=0 TO 62:POKE 832+I,255:NEXT:POKE 2040,13:POKE 2041,13\n" +
                    "POKE 53250,64:POKE 53251,100:POKE 53264,2:POKE 53277,2:POKE 53271,1\n" +
                    "POKE 53248,100:POKE 53249,120:POKE 53269,3\n" +
                    // A swept, filtered sawtooth and noise, then the clock.
                    "POKE 54296,31:POKE 54295,241:POKE 54294,60:POKE 54278,240\n" +
                    "POKE 54276,33:POKE 54285,240:POKE 54280,40:POKE 54283,129\n" +
                    "POKE 56331,0:POKE 56328,0\n" +
                    "10 POKE 53248,I:POKE 54273,I:I=I+1 AND 255:GOTO 10\nRUN\n",
            )
            // Partway down a frame, at whatever cycle that is.
            original.runForCycles(12_345)
            val copy = restored(C64Snapshot.of(original).copied())
            assertContentEquals(original.saveState(), copy.saveState(), "$standard, as restored")
            for (machine in listOf(original, copy)) machine.runForSeconds(1.0)
            assertInStep(original, copy, standard.name)
            assertEquals(original.sid.level, copy.sid.level)
            assertTrue(original.sid.envelope(0) > 0, "sound was playing")
        }
    }

    @Test
    fun carriesOnInStepPartwayThroughSavingToDisk() {
        val disk = Disk.blank("STATES", "ST")
        val original = newMachine(drive = true)
        val drive = original.drive!!
        drive.disk = disk
        original.runForSeconds(3.0)
        original.type("10 PRINT 6*7\nSAVE \"PROG\",8\n")
        // The head is writing a sector: the snapshot has the disk's surface as it is now.
        original.waitFor("writing", 60) { drive.writing }
        original.runForCycles(3000)
        val snapshot = C64Snapshot.of(original, notes = mapOf("disk.name" to "blank")).copied()
        assertEquals("blank", snapshot.notes["disk.name"])
        val copy = restored(snapshot)
        for (machine in listOf(original, copy)) {
            machine.runForSeconds(20.0)
            machine.type("NEW\nLOAD \"PROG\",8\n")
            machine.runForSeconds(10.0)
            machine.type("RUN\n")
        }
        assertInStep(original, copy, "disk")
        assertContentEquals(disk.toD64(), snapshot.disk!!.toD64())
        val screen = copy.screenLines()
        assertTrue(" 42" in screen, screen.joinToString("\n"))
    }

    @Test
    fun aDiskReadAgainFromItsImageCarriesOn() {
        val disk = Disk.blank("STATES", "ST")
        val original = newMachine(drive = true)
        original.drive!!.disk = disk
        original.runForSeconds(3.0)
        original.type("10 PRINT 6*7\nSAVE \"PROG\",8\n")
        original.waitFor("writing", 60) { original.drive.writing }
        original.finishDiskWrite()
        assertTrue(!original.drive.writing)
        // As a host does that keeps the disk in its file: the sectors are the same, but laid out afresh.
        val state = C64Snapshot.of(original, disk = null)
        val copy = restored(C64Snapshot(state.standard, state.drive, state.machine, disk = Disk.parseD64(disk.toD64())).copied())
        copy.runForSeconds(20.0)
        copy.type("NEW\nLOAD \"PROG\",8\n")
        copy.runForSeconds(10.0)
        copy.type("RUN\n")
        val screen = copy.screenLines()
        assertTrue(" 42" in screen, screen.joinToString("\n"))
    }

    @Test
    fun aTapeKeepsItsRecordingAndPlace() {
        val original = newMachine()
        val tape = Tape.blank()
        original.datasette.tape = tape
        original.runForSeconds(3.0)
        original.type("10 PRINT 6*7\nSAVE \"PROG\"\n")
        original.datasette.playDown = true
        original.datasette.recordDown = true
        // Partway through recording.
        original.waitFor("recording", 30) { tape.length > 20_000 }
        val snapshot = C64Snapshot.of(original).copied()
        assertEquals(tape.position, snapshot.tape!!.position)
        val copy = restored(snapshot)
        assertTrue(copy.datasette.recording)
        for (machine in listOf(original, copy)) machine.runForSeconds(10.0)
        assertInStep(original, copy, "recording")
        assertContentEquals(tape.toTap(), snapshot.tape.toTap())

        // And partway through playing it back.
        for (machine in listOf(original, copy)) {
            machine.datasette.recordDown = false
            machine.datasette.tape!!.rewind()
            machine.runForSeconds(20.0)
            machine.type("LOAD\n")
            machine.runForSeconds(5.0)
        }
        assertTrue(original.datasette.motorRunning)
        val playing = restored(C64Snapshot.of(original).copied())
        for (machine in listOf(original, playing)) machine.runForSeconds(5.0)
        assertInStep(original, playing, "playing")
    }

    @Test
    fun aMachineJustSwitchedOnCarriesOn() {
        for (standard in VideoStandard.entries) for (drive in listOf(false, true)) {
            val original = newMachine(drive, standard)
            val copy = restored(C64Snapshot.of(original).copied())
            for (machine in listOf(original, copy)) machine.runForSeconds(3.0)
            assertInStep(original, copy, "$standard, drive $drive")
        }
    }

    @Test
    fun aStateOnlyFitsAMachineLikeIt() {
        val pal = newMachine(drive = true)
        val state = pal.saveState()
        val ntsc = assertFailsWith<IllegalArgumentException> { newMachine(drive = true, VideoStandard.NTSC).restoreState(state) }
        assertTrue("PAL" in ntsc.message!!, ntsc.message)
        val noDrive = assertFailsWith<IllegalArgumentException> { newMachine().restoreState(state) }
        assertTrue("1541" in noDrive.message!!, noDrive.message)
        assertFailsWith<IllegalArgumentException> { newMachine(drive = true).restoreState(state.copyOf(state.size - 1)) }
    }

    @Test
    fun damagedOrForeignFilesAreRefused() {
        val image = C64Snapshot.of(newMachine()).toBytes()
        assertFailsWith<IllegalArgumentException> { C64Snapshot.parse(image.copyOf(image.size - 3)) }
        assertFailsWith<IllegalArgumentException> { C64Snapshot.parse("C64-TAPE-RAW".encodeToByteArray() + ByteArray(20)) }
        val newer = image.copyOf().also { it[11] = 99 }
        assertTrue("version" in assertFailsWith<IllegalArgumentException> { C64Snapshot.parse(newer) }.message!!)
    }
}
