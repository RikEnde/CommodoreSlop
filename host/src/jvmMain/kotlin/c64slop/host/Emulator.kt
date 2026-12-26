// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.C64Machine
import c64slop.c64.C64Snapshot
import c64slop.c64.Datasette
import c64slop.c64.Disk
import c64slop.c64.Joystick
import c64slop.c64.KeyboardMatrix.Key
import c64slop.c64.KeyboardText
import c64slop.c64.Program
import c64slop.c64.Tape
import c64slop.c64.Typist
import c64slop.c64.VicII
import c64slop.c64.VideoStandard
import c64slop.c64.load
import c64slop.debugger.DebugSession
import c64slop.debugger.DebugTarget
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.zip.CRC32

/**
 * Runs one C64 on a dedicated thread in real time, one VIC-II frame (a 50th of
 * a second, or a 60th on NTSC) at a time. Adapted from Beebslop's `Emulator`.
 * [createMachine] builds a machine for a [VideoStandard]; [powerCycle] can
 * switch to the other one.
 *
 * Only the emulation thread touches the machine. Other threads talk to it
 * through [post] and read the picture through [copyFrame]. With sound on, the
 * blocking audio device sets the pace (its sample clock is the master clock);
 * without sound, the thread sleeps to match emulated time to wall time. With
 * [fastTape] on, it runs flat out while the cassette motor runs, so software
 * still sees the real timing and can't tell.
 *
 * A disk inserted from a D64 file is saved back to it when the drive's motor
 * stops after writing, when it is ejected, and when the emulator stops. One
 * built from a source has no file, so its changes stay in memory.
 *
 * [snapshot] saves the machine and its media for [restore] to carry on from,
 * as a save state.
 */
class Emulator(
    private val createMachine: (VideoStandard) -> C64Machine,
    initialStandard: VideoStandard = VideoStandard.PAL,
    private val soundEnabled: Boolean,
    private val listener: Listener,
) {
    interface Listener {
        /** Called on the emulation thread after each completed frame. */
        fun frameReady(frameCount: Long)

        /** Called on the emulation thread when the machine stops on an error. */
        fun stopped(error: Throwable)

        /** Called on the emulation thread when the cassette motor starts or stops. */
        fun motorChanged(on: Boolean) {}

        /** Called on the emulation thread when the 1541's motor starts or stops. */
        fun diskMotorChanged(on: Boolean) {}

        /** Called when a changed disk couldn't be written back to [file]; it stays in, unsaved. */
        fun diskSaveFailed(file: File, error: IOException) {}

        /** Called on the emulation thread when the machine pauses or runs again, for any reason. */
        fun pausedChanged(paused: Boolean) {}

        /** Called on the emulation thread when the debugger stops the machine. */
        fun debuggerStopped() {}
    }

    /** The disk in the drive, and the file it is saved to, if any. */
    private class Slot(val disk: Disk, var file: File?, var saved: Long)

    private val commands = ConcurrentLinkedQueue<(C64Machine) -> Unit>()
    private val frameLock = Any()
    private val published = IntArray(VicII.WIDTH * VicII.HEIGHT)
    private val typist = Typist()
    private val natural = NaturalKeyboard()
    private var machine = createMachine(initialStandard)

    /** PAL or NTSC: the machine's, or the one [powerCycle] is about to switch to. [restore] sets it when it is done. */
    @Volatile var standard: VideoStandard = initialStandard
        private set
    private var thread: Thread? = null
    private var motorRunning = false
    private var slot: Slot? = null
    private var diskMotor = false

    /**
     * An input held down: a C64 key, a joystick switch or RESTORE. [count] host
     * keys hold it, as two can share one (Shift and Up); it went down after
     * frame [since].
     */
    private class Hold(var count: Int, val since: Long)

    /** Inputs held down now, by key, by port and direction, or [RESTORE]. */
    private val holds = mutableMapOf<Any, Hold>()

    /** Inputs let go too soon, and the frame and action that let them go. */
    private val pendingReleases = mutableMapOf<Any, Pair<Long, (C64Machine) -> Unit>>()

    /** Frames left until RESTORE is let go, after a RUN/STOP + RESTORE from the menu. */
    private var restoreFrames = 0

    /** Breakpoints, stepping and snapshots; only the emulation thread touches it. */
    private val debug = DebugSession({ machine.bus.peek(it) })

    /** The frame under way, if the debugger stopped the machine partway through it. */
    private var unfinished: Frame? = null
    private var reportedPaused = false

    /** For the debugger window: its requests reach [debug] through the command queue. */
    val debugTarget: DebugTarget = debug.target(
        post = { block -> post { block() } },
        cpu = { machine.cpu },
        setPaused = { paused = it },
    )

    @Volatile private var running = false
    @Volatile var paused = false
    @Volatile var volume = 1f
    @Volatile var fastTape = false
    @Volatile var frameCount = 0L
        private set

    fun start() {
        check(thread == null)
        running = true
        thread = Thread(::run, "c64-emulation").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    fun stop() {
        running = false
        thread?.join(1000)
        thread = null
        saveDisk()
    }

    /** Run [command] on the emulation thread before the next frame. */
    fun post(command: (C64Machine) -> Unit) { commands += command }

    fun press(keys: List<Key>) = post { machine ->
        for (key in keys) hold(key, machine) { it.keyboard.press(key) }
    }

    fun release(keys: List<Key>) = post { machine ->
        for (key in keys) letGo(key, machine) { it.keyboard.release(key) }
    }

    /** RESTORE, which pulls NMI low while it is down. */
    fun setRestore(down: Boolean) = post { machine ->
        if (down) hold(RESTORE, machine) { it.keyboard.restore = true } else letGo(RESTORE, machine) { it.keyboard.restore = false }
    }

    /** Hold [input] down, doing [down] if it wasn't already. */
    private fun hold(input: Any, machine: C64Machine, down: (C64Machine) -> Unit) {
        pendingReleases -= input
        val current = holds[input]
        if (current != null) {
            current.count++
        } else {
            holds[input] = Hold(1, frameCount)
            down(machine)
        }
    }

    /**
     * Let go of [input] once nothing holds it, doing [up]. A quick tap can reach
     * this thread with its press and release together, between two frames, and
     * the C64 would never see it; so an input stays down for at least
     * [MIN_HOLD_FRAMES], long enough for the KERNAL's 60 Hz scan and for games
     * that read the keyboard or joystick once a frame.
     */
    private fun letGo(input: Any, machine: C64Machine, up: (C64Machine) -> Unit) {
        val current = holds[input] ?: return
        if (--current.count > 0) return
        holds -= input
        val earliest = current.since + MIN_HOLD_FRAMES
        if (frameCount >= earliest) up(machine) else pendingReleases[input] = earliest to up
    }

    /** Does the releases that are now due. */
    private fun releaseDue(machine: C64Machine) {
        val due = pendingReleases.filterValues { (frame, _) -> frameCount >= frame }
        for ((input, release) in due) {
            pendingReleases -= input
            release.second(machine)
        }
    }

    fun setShiftLock(on: Boolean) = post { it.keyboard.shiftLock = on }

    /** Let go of every key and both joysticks, for when key-up events may have been lost. */
    fun releaseAll() = post {
        it.keyboard.releaseAll()
        it.joystick1.releaseAll()
        it.joystick2.releaseAll()
        holds.clear()
        pendingReleases.clear()
        natural.reset()
    }

    fun naturalModifier(key: Key, down: Boolean) = post { natural.modifier(key, down) }
    fun naturalKeyDown(hostKey: Int, stroke: NaturalStroke) = post { natural.keyDown(hostKey, stroke) }
    fun naturalKeyUp(hostKey: Int) = post { natural.keyUp(hostKey) }

    /** Move the joystick in port 1 or 2. */
    fun joystick(port: Int, direction: Joystick.Direction, down: Boolean) = post { machine ->
        fun stick(m: C64Machine) = if (port == 1) m.joystick1 else m.joystick2
        val input = port to direction
        if (down) hold(input, machine) { stick(it).press(direction) } else letGo(input, machine) { stick(it).release(direction) }
    }

    /** A reset button on the user port: RAM survives, so a program in memory can often be restarted. */
    fun reset() = post {
        typist.cancel(it)
        it.reset()
    }

    /**
     * RUN/STOP + RESTORE: the KERNAL's NMI handler sees RUN/STOP held and
     * restores the screen and I/O, stopping a BASIC program.
     */
    fun runStopRestore() = post {
        typist.enqueueChord(listOf(Key.RUN_STOP), holdFrames = RESTORE_FRAMES) { machine ->
            machine.keyboard.restore = true
            restoreFrames = RESTORE_FRAMES
        }
    }

    /** Press keys together briefly, for keys a menu click can't hold down. */
    fun tap(vararg keys: Key) = post { typist.enqueueChord(keys.toList()) }

    /** Set or clear a breakpoint, as for --break; the debugger window has [debugTarget]. */
    fun setBreakpoint(address: Int, on: Boolean) = debugTarget.setBreakpoint(address, on)

    /** Type [text]; characters the C64 cannot type are skipped and returned. */
    fun type(text: String, delayFrames: Int = 0): Set<Char> {
        val skipped = text.filter { it != '\t' && it != '\r' && !KeyboardText.canType(it) }.toSet()
        post { typist.enqueue(text, delayFrames) }
        return skipped
    }

    /** Type each line of [text] at BASIC's prompt, the next once the prompt is back, as after a `LOAD`. */
    fun typeCommands(text: String, delayFrames: Int = 0) = post { typist.enqueueCommands(text, delayFrames) }

    fun cancelTyping() = post { typist.cancel(it) }

    /**
     * Put [program] in memory after [delayFrames], as `LOAD "NAME",8,1` would,
     * then type `RUN` if it is BASIC and [run] is set.
     */
    fun loadProgram(program: Program, run: Boolean, delayFrames: Int = 0) = post {
        typist.enqueueAction(delayFrames) { machine -> machine.load(program) }
        if (run && program.isBasic) typist.enqueue("RUN\n")
    }

    /** Put a cassette in the datasette, as it is wound. */
    fun insertTape(cassette: Tape) = post { it.datasette.tape = cassette }

    /** Take the cassette out; the keys pop up. */
    fun ejectTape() = post {
        it.datasette.tape = null
        it.datasette.playDown = false
        it.datasette.recordDown = false
    }

    /** Rewind to the start; like the real datasette, this lets PLAY and RECORD up. */
    fun rewindTape() = post {
        it.datasette.playDown = false
        it.datasette.recordDown = false
        it.datasette.tape?.rewind()
    }

    /** Press PLAY, PLAY and RECORD, or STOP (both false). */
    fun setTapeKeys(play: Boolean, record: Boolean) = post {
        it.datasette.playDown = play || record
        it.datasette.recordDown = record
    }

    /** The cassette as a TAP image, delivered to [receive] on the emulation thread. */
    fun exportTape(receive: (ByteArray?) -> Unit) = post { receive(it.datasette.tape?.toTap()) }

    /** Put [disk] in the drive; if [file] is given, changes are saved to it. */
    fun insertDisk(disk: Disk, file: File?) = post {
        saveDisk()
        slot = Slot(disk, file, disk.changes)
        it.drive?.disk = disk
    }

    fun ejectDisk() = post {
        saveDisk()
        slot = null
        it.drive?.disk = null
    }

    fun setWriteProtected(on: Boolean) = post { slot?.disk?.writeProtected = on }

    /**
     * Write the disk to [file], and save later changes there too.
     * [done] gets null, or the error, on the emulation thread.
     */
    fun saveDiskAs(file: File, done: (IOException?) -> Unit) = post {
        val current = slot
        if (current == null) {
            done(IOException("There is no disk in the drive."))
            return@post
        }
        try {
            DiskFile.save(current.disk, file)
            current.file = file
            current.saved = current.disk.changes
            done(null)
        } catch (e: IOException) {
            done(e)
        }
    }

    /** Writes a changed disk back to its file. */
    private fun saveDisk() {
        val current = slot ?: return
        val file = current.file ?: return
        if (current.disk.changes == current.saved) return
        current.saved = current.disk.changes
        try {
            DiskFile.save(current.disk, file)
        } catch (e: IOException) {
            // Don't keep failing: the disk stays in, and Save Disk As can still save it.
            current.file = null
            listener.diskSaveFailed(file, e)
        }
    }

    /**
     * Switch off and on: fresh RAM and chips, built for [newStandard]. The
     * cassette and disk stay in, the datasette's keys as they were.
     */
    fun powerCycle(newStandard: VideoStandard = standard) {
        standard = newStandard
        post { old -> replaceMachine(old, newStandard) }
    }

    private fun replaceMachine(old: C64Machine, newStandard: VideoStandard) {
        val fresh = createMachine(newStandard)
        fresh.datasette.tape = old.datasette.tape
        fresh.datasette.playDown = old.datasette.playDown
        fresh.datasette.recordDown = old.datasette.recordDown
        fresh.drive?.disk = slot?.disk
        switchTo(fresh, old)
    }

    /** Runs [fresh] from now on, with nothing held or being typed; SHIFT LOCK follows the host's Caps Lock, so it stays. */
    private fun switchTo(fresh: C64Machine, old: C64Machine) {
        typist.cancel(old)
        natural.reset()
        holds.clear()
        pendingReleases.clear()
        restoreFrames = 0
        unfinished = null
        fresh.keyboard.shiftLock = old.keyboard.shiftLock
        machine = fresh
        paused = false
    }

    /**
     * Hands [receive], on the emulation thread, a copy of the machine and its
     * media as they are between frames, with [notes] for the host. A write to
     * the disk is finished first. With [embedDisk] off, a disk saved to a file
     * is saved now and left out, its file named in the notes, for [restore] to
     * read again: the state to resume from does that, so the file stays the
     * disk's only copy. A named state keeps its own copy, so it still works later.
     */
    fun snapshot(notes: Map<String, String>, embedDisk: Boolean, receive: (C64Snapshot) -> Unit) = post {
        // The tape and disk go on changing while the host saves them: give it its own.
        receive(C64Snapshot.parse(takeSnapshot(it, notes, embedDisk).toBytes()))
    }

    /** [snapshot] of the machine as [stop] left it, taken on the calling thread. */
    fun snapshotAfterStop(notes: Map<String, String>, embedDisk: Boolean): C64Snapshot {
        check(thread == null) { "Stop the emulator first" }
        return takeSnapshot(machine, notes, embedDisk)
    }

    private fun takeSnapshot(machine: C64Machine, notes: Map<String, String>, embedDisk: Boolean): C64Snapshot {
        machine.finishDiskWrite()
        val current = slot
        val file = current?.file
        if (current == null || file == null || embedDisk) return C64Snapshot.of(machine, current?.disk, notes)
        saveDisk()
        if (current.file == null) return C64Snapshot.of(machine, current.disk, notes) // It couldn't be saved: keep this copy.
        val where = mapOf(
            DISK_FILE_NOTE to file.absolutePath,
            DISK_PROTECTED_NOTE to current.disk.writeProtected.toString(),
            DISK_CHECKSUM_NOTE to checksum(current.disk),
        )
        return C64Snapshot.of(machine, null, notes + where)
    }

    /**
     * Carries on from [snapshot] on the machine [newMachine] makes, which must
     * be like the one saved, with its tape and disk; the ones in now come out.
     * A disk it left in a file is read from there again, write protected as it
     * was; if that fails the drive is left empty and its file is named in the
     * list [done] gets. A disk that came in the snapshot has no file: Save Disk
     * As keeps its changes. [done] gets that list, or the error that kept the
     * machine as it was, on the emulation thread. [powerCycle] goes back to the
     * machines this emulator was made with.
     */
    fun restore(
        snapshot: C64Snapshot,
        newMachine: () -> C64Machine,
        done: (missing: List<String>, error: Exception?) -> Unit = { _, _ -> },
    ) = post { old ->
        val missing = ArrayList<String>()
        var sameDisk = true
        val path = snapshot.notes[DISK_FILE_NOTE]
        val restored = snapshot.disk?.let { Slot(it, null, it.changes) } ?: path?.let {
            try {
                val file = File(it)
                val disk = DiskFile.load(file)
                if (snapshot.notes[DISK_PROTECTED_NOTE] == "true") disk.writeProtected = true
                sameDisk = checksum(disk) == snapshot.notes[DISK_CHECKSUM_NOTE]
                Slot(disk, file.takeUnless(::isBundled), disk.changes)
            } catch (e: IOException) {
                missing += it
                sameDisk = false
                null
            }
        }
        val fresh = try {
            newMachine().also { fresh ->
                fresh.datasette.tape = snapshot.tape
                fresh.drive?.disk = restored?.disk
                snapshot.restoreInto(fresh)
                // Not the disk the DOS knows: slide it in again, so that it forgets the old one's directory and BAM.
                if (!sameDisk) fresh.drive?.disk = restored?.disk
            }
        } catch (e: Exception) {
            done(emptyList(), e)
            return@post
        }
        saveDisk()
        slot = restored
        switchTo(fresh, old)
        standard = fresh.standard
        done(missing, null)
    }

    /** What is on [disk], to tell whether its file has changed. */
    private fun checksum(disk: Disk): String = CRC32().apply { update(disk.toD64()) }.value.toString(16)

    fun copyFrame(destination: IntArray) {
        synchronized(frameLock) { published.copyInto(destination) }
    }

    /** Runs what [post] queued. One that fails pauses the machine, as an error in the machine does; the rest still run. */
    private fun runCommands() {
        while (true) {
            val command = commands.poll() ?: return
            try {
                command(machine)
            } catch (e: Exception) {
                paused = true
                listener.stopped(e)
            }
        }
    }

    private fun run() {
        val audio = if (soundEnabled) AudioOutput.open(SAMPLE_RATE, SAMPLE_RATE / 15) else null
        try {
            runWith(audio)
        } finally {
            audio?.close()
        }
    }

    private fun runWith(audio: AudioOutput?) {
        val samples = FloatArray(SAMPLE_RATE / 5)
        var soundMachine: C64Machine? = null
        var paceStart = System.nanoTime()
        var paceCycles = 0L
        while (running) {
            runCommands()
            if (audio != null && machine !== soundMachine) {
                machine.sid.startSampling(SAMPLE_RATE, samples.size)
                soundMachine = machine
            }
            val isPaused = paused
            if (isPaused != reportedPaused) {
                reportedPaused = isPaused
                debug.pausedChanged(isPaused)
                listener.pausedChanged(isPaused)
            }
            debug.tick(machine.cpu, isPaused, frameCount)
            if (isPaused) {
                audio?.rest()
                Thread.sleep(10)
                paceStart = System.nanoTime()
                paceCycles = 0
                continue
            }
            val elapsed = try {
                runField()
            } catch (e: Exception) {
                paused = true
                listener.stopped(e)
                continue
            }
            if (fastTape && tapeMoving(machine.datasette)) {
                soundMachine?.sid?.drainSamples(samples)
                audio?.rest()
                paceStart = System.nanoTime()
                paceCycles = 0
                continue
            }
            if (audio != null) {
                audio.write(samples, soundMachine!!.sid.drainSamples(samples), volume)
                continue
            }
            paceCycles += elapsed
            val ahead = paceStart + paceCycles * 1_000_000_000L / machine.standard.cyclesPerSecond - System.nanoTime()
            if (ahead > 0) {
                Thread.sleep(ahead / 1_000_000, (ahead % 1_000_000).toInt())
            } else if (ahead < -100_000_000) {
                // Fell far behind (host stall): don't try to catch up.
                paceStart = System.nanoTime()
                paceCycles = 0
            }
        }
    }

    /**
     * Runs one frame and publishes the picture, or runs until the debugger stops
     * the machine partway through one; returns the elapsed cycles. A frame the
     * debugger stopped is finished on the next call, and its once-a-frame work
     * (held inputs, typing, keys, RESTORE) isn't repeated.
     */
    private fun runField(): Long {
        val machine = machine
        val start = machine.clock.cycles
        val frame = unfinished ?: Frame(start, machine.vic.frames).also {
            releaseDue(machine)
            typist.onFrame(machine)
            natural.onFrame(machine.keyboard)
            if (restoreFrames > 0 && --restoreFrames == 0) machine.keyboard.restore = false
        }
        val cpu = machine.cpu
        val debug = debug
        val finished = runFrame(machine, frame, { debug.shouldStop(cpu) }, { debug.stepped(cpu) })
        val elapsed = machine.clock.cycles - start
        if (!finished) {
            unfinished = frame
            paused = true
            // The frame isn't finished: show what the program has drawn so far.
            synchronized(frameLock) { machine.vic.drawScreenInto(published) }
            listener.frameReady(frameCount)
            listener.debuggerStopped()
            return elapsed
        }
        unfinished = null
        synchronized(frameLock) { machine.vic.pixels.copyInto(published) }
        listener.frameReady(++frameCount)
        val motor = machine.datasette.motorRunning
        if (motor != motorRunning) {
            motorRunning = motor
            listener.motorChanged(motor)
        }
        val spinning = machine.drive?.motorOn == true
        if (spinning != diskMotor) {
            diskMotor = spinning
            listener.diskMotorChanged(spinning)
            // The DOS stops the motor a moment after the last access: a good time to save.
            if (!spinning) saveDisk()
        }
        if (machine.cpu.halted) {
            // Like the real machine, a jammed CPU leaves the display running and
            // only a reset recovers it. Pause so the user knows why it froze.
            paused = true
            val address = (machine.cpu.programCounter - 1) and 0xFFFF
            debug.stopped("Halted by JAM at $%04X".format(address))
            listener.stopped(IllegalStateException("The 6510 executed a JAM opcode at $%04X and halted.".format(address)))
        }
        return elapsed
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        private const val RESTORE_FRAMES = 5

        /** The least time an input stays down: 3 frames, 60 ms. */
        private const val MIN_HOLD_FRAMES = 3

        /** RESTORE's place in the held inputs. */
        private const val RESTORE = "RESTORE"

        /** Notes in a snapshot about a disk left in its file: where that is, and how the disk was. */
        const val DISK_FILE_NOTE = "disk.file"
        const val DISK_PROTECTED_NOTE = "disk.protected"
        private const val DISK_CHECKSUM_NOTE = "disk.checksum"

        /** The motor runs with a tape to play or record; past the end there's nothing to hurry to. */
        internal fun tapeMoving(datasette: Datasette): Boolean {
            val cassette = datasette.tape ?: return false
            return datasette.motorRunning && (datasette.recording || !cassette.atEnd)
        }

        /** Runs one frame; returns the elapsed cycles. */
        fun runFrame(machine: C64Machine): Long {
            val start = machine.clock.cycles
            runFrame(machine, Frame(start, machine.vic.frames))
            return machine.clock.cycles - start
        }

        /**
         * Runs [frame]: on to the VIC-II's next wrap to raster line 0, which is
         * always [VideoStandard.cyclesPerFrame] cycles.
         *
         * [shouldStop] is asked before each step and [stepped] told after it,
         * for a debugger. True means the frame is done; false means
         * [shouldStop] stopped it, and calling again with the same [frame]
         * carries on where it left off.
         */
        inline fun runFrame(
            machine: C64Machine,
            frame: Frame,
            shouldStop: () -> Boolean = { false },
            stepped: () -> Unit = {},
        ): Boolean {
            while (machine.vic.frames == frame.field) {
                if (shouldStop()) return false
                machine.step()
                stepped()
            }
            return true
        }
    }
}

/** A frame under way: the cycle it started at, and the VIC-II's frame count then; it ends when that changes. */
class Frame(val start: Long, val field: Long)
