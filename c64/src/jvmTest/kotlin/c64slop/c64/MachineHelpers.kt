// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

import java.io.File

val romDirectory = File(System.getProperty("c64slop.romDirectory") ?: "roms")

/** A fresh machine with the real ROMs. With [drive], a 1541 is device 8. */
fun newMachine(drive: Boolean = false, standard: VideoStandard = VideoStandard.PAL): C64Machine {
    fun rom(name: String) = File(romDirectory, name).readBytes()
    return C64Machine(rom("kernal.rom"), rom("basic.rom"), rom("chargen.rom"), if (drive) rom("dos1541.rom") else null, standard)
}

/** Run [block] on a machine that has booted to `READY.`. */
fun withBootedMachine(block: (C64Machine) -> Unit) {
    val machine = newMachine()
    machine.runForSeconds(3.0)
    block(machine)
}

fun C64Machine.frames(count: Int) = runForCycles(count.toLong() * standard.cyclesPerFrame)

/** Type [text] through the keyboard matrix and wait until it has all gone in. */
fun C64Machine.type(text: String) {
    val typist = Typist()
    typist.enqueue(text)
    var frames = 0
    while (typist.busy) {
        typist.onFrame(this)
        frames(1)
        check(++frames < 20_000) { "typing did not finish" }
    }
    frames(10)
}

fun C64Machine.pixel(x: Int, y: Int): Int = vic.pixels[y * VicII.WIDTH + x]
