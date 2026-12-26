// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.C64Machine
import c64slop.c64.VicII
import c64slop.host.Options
import c64slop.host.Roms
import c64slop.host.USAGE
import c64slop.host.disassemble
import c64slop.host.runHeadless
import java.awt.GraphicsEnvironment
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/** Writes [machine]'s last frame to [file] as a PNG, as the window shows it at scale 1. */
fun saveScreenshot(machine: C64Machine, file: File) {
    val view = ScreenPanel.view(machine.standard)
    val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_RGB)
    image.setRGB(0, 0, view.width, view.height, machine.vic.pixels, view.y * VicII.WIDTH + view.x, VicII.WIDTH)
    file.absoluteFile.parentFile?.mkdirs()
    ImageIO.write(image, "png", file)
}

/**
 * Swing draws its own cross-platform look (Metal) unless told otherwise. Use the
 * host's instead: Aqua on macOS, Windows on Windows, GTK where available. Must run
 * before any component is made; if the host's look fails to load, Metal stays.
 */
fun useSystemLookAndFeel() {
    if (GraphicsEnvironment.isHeadless()) return
    try {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (e: Exception) {
        System.err.println("Keeping Swing's own look: ${e.message}")
    }
}

fun main(args: Array<String>) {
    System.setProperty("apple.awt.application.name", "C64slop")
    System.setProperty("apple.laf.useScreenMenuBar", "true")
    useSystemLookAndFeel()

    val options = try {
        Options.parse(args)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        System.err.println(USAGE)
        exitProcess(2)
    }
    val roms = try {
        Roms.load(options.romDirectory, options.drive)
    } catch (e: IOException) {
        val message = if (options.romDirectory == null) {
            "${e.message}\n\nThis build is incomplete. Pass --roms DIR with the C64 kernal.rom, " +
                "basic.rom and chargen.rom."
        } else {
            "${e.message}\n\nPut the C64 kernal.rom (8 KiB), basic.rom (8 KiB) and chargen.rom (4 KiB) " +
                "in that directory, and dos1541.rom (16 KiB) for a disk drive, or leave out --roms " +
                "to use the built-in ones."
        }
        System.err.println(message)
        if (options.screenshot == null && options.disassemble == null && !GraphicsEnvironment.isHeadless()) {
            JOptionPane.showMessageDialog(null, message, "C64slop", JOptionPane.ERROR_MESSAGE)
        }
        exitProcess(1)
    }
    if (roms.dos == null && (options.disk != null || options.run != null || options.debugPort != null)) {
        val where = options.romDirectory?.let { "put dos1541.rom in ${it.path}" } ?: "this build has no dos1541.rom"
        val option = when {
            options.run != null -> "--run"
            options.disk != null -> "--disk"
            else -> "--debug-port"
        }
        System.err.println("$option needs the 1541: $where, and don't pass --no-drive.")
        exitProcess(2)
    }
    if (options.screenshot != null || options.disassemble != null) {
        val run = try {
            runHeadless(roms, options)
        } catch (e: IOException) {
            System.err.println("Couldn't load a tape, disk or program:\n${e.message}")
            exitProcess(1)
        }
        val machine = run.machine
        if (options.breakpoints.isNotEmpty()) {
            println(
                if (run.breakpoint != null) "Breakpoint at %04X: %s".format(run.breakpoint, machine.cpu.state().summary)
                else "No breakpoint reached in ${options.screenshotFrames} frames: ${machine.cpu.state().summary}",
            )
        }
        options.disassemble?.let { println(disassemble(machine, it, options.origin ?: it.first)) }
        options.screenshot?.let {
            saveScreenshot(machine, it)
            println("Saved ${it.path}")
        }
        return
    }
    SwingUtilities.invokeLater { EmulatorWindow(roms, options).show() }
}
