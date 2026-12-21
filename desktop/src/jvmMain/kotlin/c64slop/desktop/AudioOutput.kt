// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** 16-bit mono PCM output. [write] blocks when the device buffer is full. */
class AudioOutput private constructor(private val line: SourceDataLine, sampleRate: Int) {
    private var bytes = ByteArray(0)
    private val fade = SoundFade(delay = sampleRate / 50, ramp = sampleRate / 200)
    private var volume = 0f

    /** Plays the first [count] of [samples], which it may change. */
    fun write(samples: FloatArray, count: Int, volume: Float) {
        this.volume = volume
        fade.apply(samples, count)
        send(samples, count)
    }

    /** No more sound for now: ends it without a click. Does nothing when called again. */
    fun rest() {
        val end = fade.rest()
        if (end.isNotEmpty()) send(end, end.size)
    }

    private fun send(samples: FloatArray, count: Int) {
        if (bytes.size < count * 2) bytes = ByteArray(count * 2)
        for (i in 0 until count) {
            val value = (samples[i] * volume * Short.MAX_VALUE).toInt().coerceIn(-32768, 32767)
            bytes[i * 2] = value.toByte()
            bytes[i * 2 + 1] = (value shr 8).toByte()
        }
        line.write(bytes, 0, count * 2)
    }

    fun close() {
        line.stop()
        line.flush()
        line.close()
    }

    companion object {
        /** Opens the default device, or returns null if there is none. */
        fun open(sampleRate: Int, bufferSamples: Int): AudioOutput? = try {
            val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
            val line = AudioSystem.getSourceDataLine(format)
            line.open(format, bufferSamples * 2)
            line.start()
            AudioOutput(line, sampleRate)
        } catch (e: Exception) {
            System.err.println("Sound disabled: ${e.message}")
            null
        }
    }
}
