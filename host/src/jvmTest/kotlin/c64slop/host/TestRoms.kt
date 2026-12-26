// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import java.io.File

val romDirectory = File(System.getProperty("c64slop.romDirectory") ?: "../roms")

/** The real ROMs, from roms/. */
fun testRoms(): Roms = Roms.load(romDirectory)
