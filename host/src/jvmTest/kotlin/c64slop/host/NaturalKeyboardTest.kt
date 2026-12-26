// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.host

import c64slop.c64.KeyboardMatrix.Key
import c64slop.c64.KeyboardText
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Natural layout on the real ROM: symbols whose SHIFT differs between the keyboards type as the host's do. */
class NaturalKeyboardTest {
    @Test
    fun typesWithShiftInEitherState() {
        val machine = testRoms().newMachine()
        val natural = NaturalKeyboard()
        machine.runForSeconds(3.0)
        fun frames(count: Int) = repeat(count) {
            natural.onFrame(machine.keyboard)
            machine.runForCycles(machine.standard.cyclesPerFrame.toLong())
        }
        // Symbols as the window's KeyMapping gives them; letters follow the host's SHIFT.
        fun tap(char: Char, shift: Boolean = false) {
            val stroke = if (char.isLetter()) NaturalStroke(KeyboardText.letter(char)) else NaturalStroke.forCharacter(char)!!
            if (shift) natural.modifier(Key.LEFT_SHIFT, true)
            natural.keyDown(char.code, stroke)
            frames(3)
            natural.keyUp(char.code)
            if (shift) natural.modifier(Key.LEFT_SHIFT, false)
            frames(3)
        }
        tap('=')
        tap('+', shift = true)
        tap(':', shift = true)
        tap('@', shift = true)
        tap('(', shift = true)
        tap('a')
        // Shifted, a letter is a graphics character in the power-on character set.
        tap('A', shift = true)
        val screen = machine.screenLines()
        assertEquals("=+:@(A#", screen[6], screen.joinToString("\n"))
    }
}
