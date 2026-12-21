// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

/**
 * Keeps sound that stops and starts from clicking. The machine can stop with
 * its speaker at either end of the wave, so [rest] brings the level back to
 * silence gently. Sound then stays silent for the first [delay] samples and
 * fades in over [ramp] more, so stepping through a program during a note,
 * which plays a few samples at a time, makes no noise.
 */
internal class SoundFade(private val delay: Int, private val ramp: Int) {
    private var played = 0
    private var last = 0f

    /** Fades the first [count] of [samples] in place, as far as they need it. */
    fun apply(samples: FloatArray, count: Int) {
        for (i in 0 until count) {
            if (played >= delay + ramp) break
            samples[i] *= (played - delay).coerceAtLeast(0).toFloat() / ramp
            played++
        }
        if (count > 0) last = samples[count - 1]
    }

    /** The sound has stopped: returns the samples that end it, none if it is silent. */
    fun rest(): FloatArray {
        val from = last
        last = 0f
        played = 0
        if (from == 0f) return FloatArray(0)
        return FloatArray(ramp) { from * (ramp - 1 - it) / ramp }
    }
}
