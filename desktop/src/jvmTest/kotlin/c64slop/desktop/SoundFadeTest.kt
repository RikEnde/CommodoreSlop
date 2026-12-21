// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SoundFadeTest {
    private val fade = SoundFade(delay = 100, ramp = 50)

    private fun play(count: Int) = FloatArray(count) { 1f }.also { fade.apply(it, count) }

    @Test
    fun shortStepsAreSilent() {
        repeat(20) {
            assertTrue(play(30).all { it == 0f })
            assertEquals(0, fade.rest().size)
        }
    }

    @Test
    fun soundStartsAndStopsWithoutJumps() {
        val sound = play(120) + play(180)
        assertTrue(sound.drop(150).all { it == 1f }, "full level once it has faded in")
        val all = floatArrayOf(0f) + sound + fade.rest()
        assertTrue(all.toList().zipWithNext().all { (a, b) -> abs(a - b) < 0.03f })
        assertEquals(0f, all.last())
        assertEquals(0, fade.rest().size, "it is silent already")
        assertEquals(0f, play(1)[0], "and fades in again")
    }
}
