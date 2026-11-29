// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import c64slop.c64.Disk
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class D64WriterTest {
    private class Entry(val type: Int, val name: String, val blocks: Int, val contents: List<Int>)

    /** The directory of [image], read as the DOS reads it, with each file's contents from its chain of sectors. */
    private fun directory(image: ByteArray): List<Entry> {
        fun byte(track: Int, sector: Int, index: Int) = image[D64Writer.sectorOffset(track, sector) + index].toInt() and 0xFF
        val entries = mutableListOf<Entry>()
        var track = byte(18, 0, 0)
        var sector = byte(18, 0, 1)
        while (track != 0) {
            for (entry in 0 until 8) {
                val base = entry * 32
                val type = byte(track, sector, base + 2)
                if (type == 0) continue
                val name = (0 until 16).map { byte(track, sector, base + 5 + it) }.takeWhile { it != 0xA0 }.map { it.toChar() }.joinToString("")
                val contents = mutableListOf<Int>()
                var t = byte(track, sector, base + 3)
                var s = byte(track, sector, base + 4)
                while (true) {
                    val nextTrack = byte(t, s, 0)
                    val nextSector = byte(t, s, 1)
                    val last = if (nextTrack == 0) nextSector else 255
                    for (i in 2..last) contents += byte(t, s, i)
                    if (nextTrack == 0) break
                    t = nextTrack
                    s = nextSector
                }
                entries += Entry(type, name, byte(track, sector, base + 30) or (byte(track, sector, base + 31) shl 8), contents)
            }
            val next = byte(track, sector, 0) to byte(track, sector, 1)
            track = next.first
            sector = next.second
        }
        return entries
    }

    private fun freeBlocks(image: ByteArray): Int =
        (1..D64Writer.TRACKS).filter { it != 18 }.sumOf { image[D64Writer.sectorOffset(18, 0) + 4 * it].toInt() and 0xFF }

    @Test
    fun writesFilesTheDosCanFind() {
        val code = ByteArray(600) { it.toByte() }
        val files = listOf(PrgFile("HELLO", 0x0801, 0x0801, byteArrayOf(0, 0)), PrgFile("CODE", 0xC000, 0xC000, code))
        val image = D64Writer.write(files, "HELLO")
        assertEquals(174_848, image.size)
        val entries = directory(image)
        assertEquals(listOf("HELLO", "CODE"), entries.map { it.name })
        assertEquals(listOf(0x82, 0x82), entries.map { it.type })
        // The load address, then the data: 602 bytes are 3 sectors of 254.
        assertEquals(listOf(0x00, 0xC0) + code.map { it.toInt() and 0xFF }, entries[1].contents)
        assertEquals(listOf(1, 3), entries.map { it.blocks })
        assertEquals(664 - 4, freeBlocks(image))
        assertEquals("HELLO", Disk.parseD64(image).name)
    }

    @Test
    fun survivesTheDrivesOwnEncoding() {
        val image = D64Writer.write(listOf(PrgFile("X", 0x1000, 0x1000, ByteArray(3000) { (it * 7).toByte() })), "TEST", "AB")
        assertContentEquals(image, Disk.parseD64(image).toD64())
    }

    @Test
    fun spreadsTheDirectoryOverMoreSectors() {
        val files = (1..20).map { PrgFile("FILE$it", 0x1000, 0x1000, byteArrayOf(it.toByte())) }
        assertEquals(files.map { it.name }, directory(D64Writer.write(files, "MANY")).map { it.name })
    }

    @Test
    fun refusesWhatDoesntFit() {
        val big = ByteArray(0xFFFF - 0x0801)
        val files = (1..7).map { PrgFile("BIG$it", 0x0801, 0x0801, big) }
        assertFailsWith<IllegalArgumentException> { D64Writer.write(files, "FULL") }
        assertFailsWith<IllegalArgumentException> { D64Writer.write(listOf(PrgFile("A", 0, 0, ByteArray(1)), PrgFile("A", 0, 0, ByteArray(1))), "SAME") }
        assertFailsWith<IllegalArgumentException> { PrgFile("SEVENTEEN CHARS..", 0, 0, ByteArray(1)) }
        assertFailsWith<IllegalArgumentException> { PrgFile("A*", 0, 0, ByteArray(1)) }
        assertFailsWith<IllegalArgumentException> { PrgFile("lower", 0, 0, ByteArray(1)) }
        assertFailsWith<IllegalArgumentException> { PrgFile("", 0, 0, ByteArray(1)) }
        assertFailsWith<IllegalArgumentException> { PrgFile("BIG", 0xFF00, 0, ByteArray(0x101)) }
    }

    @Test
    fun runsBasicWithRunAndCodeWithSys() {
        assertEquals("LOAD\"HELLO\",8\nRUN", PrgFile.basic("HELLO", byteArrayOf(0, 0)).runCommand)
        assertEquals("LOAD\"CODE\",8,1\nSYS49168", PrgFile("CODE", 0xC000, 0xC010, ByteArray(0x20)).runCommand)
    }
}
