// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

/**
 * A program file as the 1541 stores it (type PRG): a [name] of up to 16
 * characters, the address it [load]s at and its [data]. On disk the file is
 * the load address, low byte first, then the data. [exec], where machine code
 * starts, isn't stored: it is the `SYS` address [runCommand] types.
 */
class PrgFile(val name: String, val load: Int, val exec: Int, val data: ByteArray) {
    init {
        require(name.length in 1..MAX_NAME_LENGTH) { "A disk file name is 1 to $MAX_NAME_LENGTH characters, not \"$name\"" }
        require(name.all { it in NAME_CHARACTERS }) { "A disk file name has only capitals, digits, spaces, '-', '.' and '+': \"$name\"" }
        require(load in 0..0xFFFF && exec in 0..0xFFFF) { "Load and start addresses are 16 bits" }
        require(data.size <= 0x10000 - load) { "\"$name\" runs past \$FFFF" }
    }

    /** True for a BASIC program, which loads at `$0801`, where `RUN` starts it. */
    val isBasic: Boolean get() = load == BASIC_START

    /** The file's bytes on disk: the load address, low byte first, then the data. */
    fun image(): ByteArray = byteArrayOf(load.toByte(), (load shr 8).toByte()) + data

    /**
     * What to type at BASIC's prompt to load and run it from drive 8:
     * `LOAD"NAME",8` then `RUN` on a second line, or for machine code
     * `LOAD"NAME",8,1`, which loads it at its own address, then `SYS` its start
     * in decimal. Machine code at `$0801`, behind a BASIC line that `SYS`es it,
     * counts as BASIC.
     *
     * Type the second line once `READY.` is back: the KERNAL doesn't read the
     * keyboard while it loads. After a `LOAD` of machine code, BASIC's end of
     * program is the end of the code, as after any `LOAD`; type `NEW` before
     * using variables.
     */
    val runCommand: String
        get() = if (isBasic) "LOAD\"$name\",8\nRUN" else "LOAD\"$name\",8,1\nSYS$exec"

    companion object {
        const val MAX_NAME_LENGTH = 16

        /** What the devkit lets a file name hold: what can be typed, without the DOS's `*`, `?`, `:`, `,`, `=` and `@`. */
        private val NAME_CHARACTERS = ('A'..'Z') + ('0'..'9') + listOf(' ', '-', '.', '+')

        /** Where BASIC keeps its program. */
        const val BASIC_START = BasicTokeniser.BASIC_START

        /** A tokenised program from [BasicTokeniser], as BASIC's `SAVE` would write it. */
        fun basic(name: String, program: ByteArray) = PrgFile(name, BASIC_START, BASIC_START, program)

        /** Assembled code, loaded where it was assembled for and started at [exec]. */
        fun machineCode(name: String, assembly: Assembly, exec: Int = assembly.start) =
            PrgFile(name, assembly.start, exec, assembly.code)
    }
}
