// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.c64

import c64slop.cpu.StateReader
import c64slop.cpu.StateWriter

// Fixed-size arrays and floats in a save state, for the chips.

internal fun StateWriter.booleans(value: BooleanArray) {
    for (flag in value) boolean(flag)
}

internal fun StateWriter.float(value: Float) = int(value.toRawBits())

/** Fills [into], which must be the size saved, with values that must all be in [range]. */
internal fun StateReader.intsInto(into: IntArray, range: IntRange) {
    val saved = ints()
    require(saved.size == into.size && saved.all { it in range }) { "The save state is damaged" }
    saved.copyInto(into)
}

/** Fills [into], which must be the size saved. */
internal fun StateReader.bytesInto(into: ByteArray) {
    val saved = bytes()
    require(saved.size == into.size) { "The save state is damaged" }
    saved.copyInto(into)
}

internal fun StateReader.booleansInto(into: BooleanArray) {
    for (i in into.indices) into[i] = boolean()
}

/** A finite float: anything else would spread through a filter and never leave it. */
internal fun StateReader.float(): Float =
    Float.fromBits(int()).also { require(it.isFinite()) { "The save state is damaged" } }
