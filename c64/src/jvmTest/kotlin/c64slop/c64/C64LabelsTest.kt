// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class C64LabelsTest {
    /** Every name in the jump table is a JMP in the real KERNAL, and the indirect ones use the named vectors. */
    @Test
    fun jumpTableMatchesTheKernal() {
        val kernal = File(romDirectory, "kernal.rom").readBytes()
        fun byte(address: Int) = kernal[address - 0xE000].toInt() and 0xFF
        val entries = (0xFF81..0xFFF3).filter { C64Labels.forAddress(it) != null }
        assertEquals(39, entries.size)
        for (address in entries) {
            assertTrue(byte(address) == 0x4C || byte(address) == 0x6C, "${C64Labels.forAddress(address)} is a JMP")
        }
        val indirect = mapOf(
            "OPEN" to "IOPEN", "CLOSE" to "ICLOSE", "CHKIN" to "ICHKIN", "CHKOUT" to "ICKOUT",
            "CLRCHN" to "ICLRCH", "CHRIN" to "IBASIN", "CHROUT" to "IBSOUT", "STOP" to "ISTOP",
            "GETIN" to "IGETIN", "CLALL" to "ICLALL",
        )
        for (address in entries) {
            val vector = indirect[C64Labels.forAddress(address)] ?: continue
            assertEquals(0x6C, byte(address), "${C64Labels.forAddress(address)} is JMP (...)")
            val pointer = byte(address + 1) or (byte(address + 2) shl 8)
            assertEquals(vector, C64Labels.forAddress(pointer), "${C64Labels.forAddress(address)} goes through $vector")
        }
    }
}
