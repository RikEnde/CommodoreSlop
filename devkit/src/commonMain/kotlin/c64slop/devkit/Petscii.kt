// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

/**
 * Source text as the C64's character set (PETSCII), the way typing it does:
 * the same rules as the emulator's typist, so a program built here is what
 * BASIC stores when the same lines are typed in.
 *
 * Letters become the unshifted letters (`$41`-`$5A`) whatever their case: in
 * the power-on character set those show as capitals, and the shifted letters
 * are graphics. PETSCII has `£` where ASCII has `\`, `↑` where it has `^` and
 * `←` where it has `_`; either spelling works. `π` is `$FF`. Tabs become spaces.
 */
internal object Petscii {
    /** The PETSCII code for [char], or null if the C64 has no such character. */
    fun code(char: Char): Int? = when (char) {
        in 'A'..'Z' -> char.code
        in 'a'..'z' -> char.code - 0x20
        '\t' -> 0x20
        in ' '..'@', '[', ']' -> char.code
        '\\', '£' -> 0x5C
        '^', '↑' -> 0x5E
        '_', '←' -> 0x5F
        'π' -> 0xFF
        else -> null
    }

    /** [text] in PETSCII; [line] is for the error if a character has no code. */
    fun encode(text: String, line: Int): IntArray = IntArray(text.length) { i ->
        val char = text[i]
        code(char) ?: throw SourceError(line, "The C64 has no character '$char' (U+${char.code.toString(16).uppercase().padStart(4, '0')})")
    }
}
