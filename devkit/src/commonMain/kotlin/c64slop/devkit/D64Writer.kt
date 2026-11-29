// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

/**
 * Writes program files to a D64 disk image as the 1541's DOS lays them out,
 * so the C64 loads them with `LOAD"NAME",8`, in C64slop or on any emulator
 * that reads D64, or on a real 1541 once the image is written to a disk.
 *
 * A D64 is the 683 sectors of a 35-track disk, 256 bytes each, in order:
 * tracks 1-17 have 21 sectors, 18-24 have 19, 25-30 have 18 and 31-35 have 17.
 * Track 18 holds the directory. Its sector 0 is the BAM: the link to the first
 * directory sector, the format `A`, a free count and a bitmap for each track
 * (a 1 bit is a free sector), and the disk's name and ID. The directory
 * sectors (18/1, then 18/4, 18/7... as the DOS spaces them) hold 8 entries of
 * 32 bytes: the type (`$82`, a closed PRG), the first sector, the name padded
 * with `$A0`, and the size in sectors.
 *
 * A file is a chain of sectors: each starts with the track and sector of the
 * next, then 254 bytes; the last has track 0 and the index of its last byte.
 * As the DOS does, files go on the tracks nearest the directory first, and
 * the sectors of a file are 10 apart, so the drive has time to handle one
 * before the next passes the head.
 */
object D64Writer {
    const val TRACKS = 35
    private const val DIRECTORY_TRACK = 18
    private const val SECTOR_SIZE = 256
    private const val DATA_PER_SECTOR = 254
    private const val INTERLEAVE = 10
    private const val DIRECTORY_INTERLEAVE = 3
    private const val ENTRIES_PER_SECTOR = 8
    private const val PRG = 0x82
    private const val PAD = 0xA0

    /**
     * A disk named [diskName], with ID [id], holding [files] in order.
     *
     * @throws IllegalArgumentException if they don't fit, or the name or ID can't be on a disk.
     */
    fun write(files: List<PrgFile>, diskName: String, id: String = "64"): ByteArray {
        require(diskName.length in 0..16 && diskName.all { Petscii.code(it) in 0x20..0x5F }) { "A disk name is up to 16 characters: \"$diskName\"" }
        require(id.length == 2 && id.all { Petscii.code(it) in 0x20..0x5F }) { "A disk ID is 2 characters: \"$id\"" }
        files.groupBy { it.name }.values.firstOrNull { it.size > 1 }?.let { throw IllegalArgumentException("Two files are called ${it[0].name}") }
        val image = ByteArray(sectorOffset(TRACKS + 1, 0))
        val used = Array(TRACKS + 1) { track -> BooleanArray(if (track == 0) 0 else sectorsPerTrack(track)) }
        fun at(track: Int, sector: Int, index: Int, value: Int) {
            image[sectorOffset(track, sector) + index] = value.toByte()
        }

        // The directory, on track 18 after the BAM.
        val directorySectors = (0 until maxOf(1, (files.size + ENTRIES_PER_SECTOR - 1) / ENTRIES_PER_SECTOR)).map { directorySector(it) }
        require(directorySectors.size <= sectorsPerTrack(DIRECTORY_TRACK) - 1) { "A disk's directory holds at most 144 files" }
        used[DIRECTORY_TRACK][0] = true
        directorySectors.forEach { used[DIRECTORY_TRACK][it] = true }
        for ((index, sector) in directorySectors.withIndex()) {
            val next = directorySectors.getOrNull(index + 1)
            at(DIRECTORY_TRACK, sector, 0, if (next == null) 0 else DIRECTORY_TRACK)
            at(DIRECTORY_TRACK, sector, 1, next ?: 0xFF)
        }

        val allocator = Allocator(used)
        for ((number, file) in files.withIndex()) {
            val chunks = file.image().toList().chunked(DATA_PER_SECTOR)
            val sectors = chunks.map { allocator.next(file.name) }
            for ((index, chunk) in chunks.withIndex()) {
                val (track, sector) = sectors[index]
                val next = sectors.getOrNull(index + 1)
                at(track, sector, 0, next?.first ?: 0)
                at(track, sector, 1, next?.second ?: (chunk.size + 1))
                chunk.forEachIndexed { i, byte -> at(track, sector, 2 + i, byte.toInt()) }
            }
            val entry = (number % ENTRIES_PER_SECTOR) * 32
            val sector = directorySectors[number / ENTRIES_PER_SECTOR]
            at(DIRECTORY_TRACK, sector, entry + 2, PRG)
            at(DIRECTORY_TRACK, sector, entry + 3, sectors[0].first)
            at(DIRECTORY_TRACK, sector, entry + 4, sectors[0].second)
            padded(file.name).forEachIndexed { i, code -> at(DIRECTORY_TRACK, sector, entry + 5 + i, code) }
            at(DIRECTORY_TRACK, sector, entry + 30, sectors.size)
            at(DIRECTORY_TRACK, sector, entry + 31, sectors.size shr 8)
        }

        // The BAM.
        at(DIRECTORY_TRACK, 0, 0, DIRECTORY_TRACK)
        at(DIRECTORY_TRACK, 0, 1, directorySectors[0])
        at(DIRECTORY_TRACK, 0, 2, 'A'.code)
        for (track in 1..TRACKS) {
            val base = 4 * track
            at(DIRECTORY_TRACK, 0, base, used[track].count { !it })
            for (sector in used[track].indices) {
                if (used[track][sector]) continue
                val index = base + 1 + sector / 8
                image[sectorOffset(DIRECTORY_TRACK, 0) + index] =
                    (image[sectorOffset(DIRECTORY_TRACK, 0) + index].toInt() or (1 shl (sector % 8))).toByte()
            }
        }
        padded(diskName).forEachIndexed { i, code -> at(DIRECTORY_TRACK, 0, 0x90 + i, code) }
        for (i in 0xA0..0xAA) at(DIRECTORY_TRACK, 0, i, PAD)
        at(DIRECTORY_TRACK, 0, 0xA2, Petscii.code(id[0])!!)
        at(DIRECTORY_TRACK, 0, 0xA3, Petscii.code(id[1])!!)
        at(DIRECTORY_TRACK, 0, 0xA5, '2'.code)
        at(DIRECTORY_TRACK, 0, 0xA6, 'A'.code)
        return image
    }

    /** Hands out free sectors in the order the DOS would. */
    private class Allocator(private val used: Array<BooleanArray>) {
        /** Tracks nearest the directory first: 17, 19, 16, 20... */
        private val order = (1..TRACKS).filter { it != DIRECTORY_TRACK }.sortedBy { (it - DIRECTORY_TRACK).let { d -> if (d < 0) -2 * d - 1 else 2 * d } }
        private var trackIndex = 0
        private var last: Int? = null

        fun next(name: String): Pair<Int, Int> {
            while (trackIndex < order.size) {
                val track = order[trackIndex]
                val sectors = used[track]
                if (sectors.all { it }) {
                    trackIndex++
                    last = null
                    continue
                }
                var sector = last?.let { (it + INTERLEAVE) % sectors.size } ?: 0
                while (sectors[sector]) sector = (sector + 1) % sectors.size
                sectors[sector] = true
                last = sector
                return track to sector
            }
            throw IllegalArgumentException("The disk is full: $name doesn't fit")
        }
    }

    /** The [index]th directory sector on track 18: 1, 4, 7... 16, then 2, 5... */
    private fun directorySector(index: Int): Int {
        val count = sectorsPerTrack(DIRECTORY_TRACK)
        var sector = 1
        val taken = mutableSetOf(0, 1)
        repeat(index) {
            sector = (sector + DIRECTORY_INTERLEAVE) % count
            while (sector in taken) sector = (sector + 1) % count
            taken += sector
        }
        return sector
    }

    private fun padded(name: String): List<Int> = List(16) { i -> name.getOrNull(i)?.let { Petscii.code(it)!! } ?: PAD }

    fun sectorsPerTrack(track: Int): Int = when {
        track <= 17 -> 21
        track <= 24 -> 19
        track <= 30 -> 18
        else -> 17
    }

    /** Where [sector] of [track] starts in the image. */
    fun sectorOffset(track: Int, sector: Int): Int = ((1 until track).sumOf { sectorsPerTrack(it) } + sector) * SECTOR_SIZE
}
