// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** Checks the keyword table against the one in the BASIC ROM, roms/basic.rom. */
class BasicKeywordsTest {
    private val rom = File(System.getProperty("c64slop.romDirectory") ?: "roms", "basic.rom").readBytes()

    @Test
    fun matchesTheTableInTheBasicRom() {
        // BASIC V2's table starts at $A09E: each keyword with the top bit set on
        // its last character, in token order from $80, then a 0.
        val fromRom = mutableListOf<String>()
        var offset = 0xA09E - 0xA000
        while (rom[offset].toInt() != 0) {
            val start = offset
            while (rom[offset].toInt() and 0x80 == 0) offset++
            val codes = (start..offset).map { rom[it].toInt() and 0x7F }
            offset++
            // PETSCII's ↑ is ASCII's ^.
            fromRom += codes.joinToString("") { (if (it == 0x5E) '^' else it.toChar()).toString() }
        }
        assertEquals(fromRom, BasicKeywords.all)
        assertEquals(0xCB, BasicKeywords.FIRST_TOKEN + BasicKeywords.all.indexOf("GO"))
        assertEquals(BasicKeywords.DATA, BasicKeywords.FIRST_TOKEN + BasicKeywords.all.indexOf("DATA"))
        assertEquals(BasicKeywords.REM, BasicKeywords.FIRST_TOKEN + BasicKeywords.all.indexOf("REM"))
        assertEquals(BasicKeywords.PRINT, BasicKeywords.FIRST_TOKEN + BasicKeywords.all.indexOf("PRINT"))
    }
}
