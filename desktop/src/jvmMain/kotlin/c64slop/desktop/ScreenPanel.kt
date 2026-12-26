// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.VicII
import c64slop.c64.VideoStandard
import c64slop.host.Emulator
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import javax.swing.JPanel

/**
 * Shows the latest picture, cropped to the [view] for the machine's
 * [standard], scaled to fit with its shape and letterboxed in black. Adapted
 * from Beebslop's `ScreenPanel`.
 */
class ScreenPanel(private val emulator: Emulator) : JPanel() {
    private val image = BufferedImage(VicII.WIDTH, VicII.HEIGHT, BufferedImage.TYPE_INT_RGB)
    private val pixels = (image.raster.dataBuffer as DataBufferInt).data

    var scale: Int = 1
        set(value) {
            field = value
            resize()
        }

    /** The television standard; the window's shape follows it. */
    var standard: VideoStandard = VideoStandard.PAL
        set(value) {
            field = value
            resize()
        }

    init {
        background = Color.BLACK
        isFocusable = true
        focusTraversalKeysEnabled = false // Tab is the C64's CTRL.
        isDoubleBuffered = true
        scale = 1
    }

    private fun resize() {
        val view = view(standard)
        preferredSize = Dimension(view.width * scale, view.height * scale)
        revalidate()
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        emulator.copyFrame(pixels)
        val view = view(standard)
        val target = fitRectangle(view, width, height)
        (g as Graphics2D).setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR,
        )
        g.drawImage(
            image,
            target.x, target.y, target.x + target.width, target.y + target.height,
            view.x, view.y, view.x + view.width, view.y + view.height,
            null,
        )
    }

    companion object {
        /**
         * The part of a PAL picture to show: the 320 x 200 display window with
         * borders of 32 pixels at the sides and 36 at the top and bottom, about
         * what a PAL television showed. The window starts at X coordinate 24
         * (picture column 124) and raster line 51.
         */
        val PAL_VIEW = Rectangle(92, 15, 384, 272)

        /**
         * The part of an NTSC picture to show: the same columns, and raster
         * lines 41-262, from the end of vertical blanking to the last line of
         * the frame. That leaves a border of 10 lines above the display window
         * and 12 below; a television also showed lines 0-12 of the next frame,
         * which are left out.
         */
        val NTSC_VIEW = Rectangle(92, 41, 384, 222)

        fun view(standard: VideoStandard): Rectangle = if (standard == VideoStandard.PAL) PAL_VIEW else NTSC_VIEW

        /** Largest rectangle the shape of [view] centred in a width x height area. */
        fun fitRectangle(view: Rectangle, width: Int, height: Int): Rectangle {
            val w = minOf(width, height * view.width / view.height)
            val h = w * view.height / view.width
            return Rectangle((width - w) / 2, (height - h) / 2, w, h)
        }
    }
}
