// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.cpu

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StateDataTest {
    @Test
    fun valuesReadBackInOrder() {
        val out = StateWriter()
        out.byte(0xAB)
        out.boolean(true)
        out.int(-2)
        out.long(0x1234_5678_9ABC_DEF0)
        out.bytes(ByteArray(100_000) { it.toByte() })
        out.ints(intArrayOf(1, -1, 0x7FFFFFFF))
        out.string("Électron")
        val input = StateReader(out.toByteArray())
        assertEquals(0xAB, input.byte())
        assertTrue(input.boolean())
        assertEquals(-2, input.int())
        assertEquals(0x1234_5678_9ABC_DEF0, input.long())
        assertContentEquals(ByteArray(100_000) { it.toByte() }, input.bytes())
        assertContentEquals(intArrayOf(1, -1, 0x7FFFFFFF), input.ints())
        assertEquals("Électron", input.string())
        assertTrue(input.atEnd)
        assertFailsWith<IllegalArgumentException> { input.byte() }
    }

    @Test
    fun aCpuCarriesOnFromItsState() {
        val memory = IntArray(0x10000)
        // LDX #0; loop: INX; STX $0200; JMP loop
        intArrayOf(0xA2, 0x00, 0xE8, 0x8E, 0x00, 0x02, 0x4C, 0x02, 0x04).copyInto(memory, 0x0400)
        memory[0xFFFC] = 0x00
        memory[0xFFFD] = 0x04
        val bus = object : MemoryBus {
            override fun read(address: Int) = memory[address]
            override fun write(address: Int, value: Int) { memory[address] = value }
        }
        val cpu = Cpu6502(bus)
        cpu.reset()
        repeat(50) { cpu.step() }
        val out = StateWriter()
        cpu.saveState(out)
        val copy = Cpu6502(bus)
        copy.restoreState(StateReader(out.toByteArray()))
        assertEquals(cpu.state(), copy.state())
        assertEquals(cpu.totalCycles, copy.totalCycles)
        assertFailsWith<IllegalArgumentException> { Cpu6502(bus).restoreState(StateReader(ByteArray(10))) }
    }
}
