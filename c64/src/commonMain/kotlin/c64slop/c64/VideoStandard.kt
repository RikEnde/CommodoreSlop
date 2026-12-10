// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

/**
 * The television standard a C64 was built for. It fixes the system clock, φ2,
 * which is divided from the colour carrier's crystal, and the VIC-II: the PAL
 * 6569 or the NTSC 6567R8, the common later NTSC chip. The mains frequency
 * that the CIAs' time-of-day clocks count differs too. Figures are from
 * Christian Bauer's *The MOS 6567/6569 video controller (VIC-II)*.
 *
 * The KERNAL tells the two apart at power-on: it sets a raster interrupt for
 * line 311, which only PAL has, and records the answer at `$02A6` (1 for PAL).
 */
enum class VideoStandard(
    /** φ2 in Hz: 17.734475 MHz / 18 for PAL, 14.31818 MHz / 14 for NTSC. */
    val cyclesPerSecond: Int,
    val cyclesPerLine: Int,
    val lines: Int,
    /** The power line's frequency, which the time-of-day clocks count. */
    val mainsHz: Int,
) {
    PAL(985_248, 63, 312, 50),
    NTSC(1_022_727, 65, 263, 60);

    val cyclesPerFrame: Int get() = cyclesPerLine * lines

    /** Frames per second: about 50.1 for PAL, 59.8 for NTSC. */
    val framesPerSecond: Double get() = cyclesPerSecond.toDouble() / cyclesPerFrame
}
