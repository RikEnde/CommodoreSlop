// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import java.awt.Color
import java.awt.Image
import java.awt.RenderingHints
import java.awt.Taskbar
import java.awt.geom.AffineTransform
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import javax.swing.JFrame

/**
 * The application icon: Commodore's C= logo in white, as on the C64's badge,
 * on the badge's warm grey, in a rounded square sized for the macOS Dock. The
 * logo is Commodore's trademark.
 *
 * The logo is drawn as shapes, so it is sharp at every size. Its proportions
 * are measured from the badge, in units of the C's outer radius: the C is a
 * ring with an inner radius of 0.53, cut off by a vertical line 0.24 right of
 * its centre; two flags sit in its opening, their slanted ends pointing apart,
 * with a thin gap between them on the centre line. Adapted from Beebslop's
 * `AppIcon`, which drew its computer from a grid of pixels instead.
 */
object AppIcon {
    /** The badge's grey-brown, behind the logo. */
    const val BADGE = 0xFF5D594F.toInt()

    // Measured from the badge, in units of the C's outer radius, from its centre.
    private const val INNER = 20.0 / 38
    private const val CUT = 9.0 / 38
    private const val FLAG_LEFT = 12.0 / 38
    private const val FLAG_OUTER = 16.0 / 38
    private const val FLAG_INNER = 2.0 / 38
    private const val FLAG_LONG = 48.0 / 38
    private const val FLAG_SHORT = 32.0 / 38

    /** The rounded square, on a canvas of 1024, as macOS draws app icons. */
    private val square = RoundRectangle2D.Double(100.0, 100.0, 824.0, 824.0, 370.0, 370.0)

    /** The C's outer radius on a canvas of 1024: the logo is 62% as wide as the square. */
    const val SCALE = 0.62 * 824 / (1 + FLAG_LONG)

    /** Where the C's centre is on a canvas of 1024, so the logo is centred. */
    const val CENTRE_X = 512 - SCALE * (FLAG_LONG - 1) / 2
    const val CENTRE_Y = 512.0

    private val logo: Area by lazy {
        val c = Area(Ellipse2D.Double(-1.0, -1.0, 2.0, 2.0))
        c.subtract(Area(Ellipse2D.Double(-INNER, -INNER, 2 * INNER, 2 * INNER)))
        c.subtract(Area(Rectangle2D.Double(CUT, -2.0, 4.0, 4.0)))
        val upper = Path2D.Double().apply {
            moveTo(FLAG_LEFT, -FLAG_OUTER)
            lineTo(FLAG_LONG, -FLAG_OUTER)
            lineTo(FLAG_SHORT, -FLAG_INNER)
            lineTo(FLAG_LEFT, -FLAG_INNER)
            closePath()
        }
        val lower = Path2D.Double().apply {
            moveTo(FLAG_LEFT, FLAG_INNER)
            lineTo(FLAG_SHORT, FLAG_INNER)
            lineTo(FLAG_LONG, FLAG_OUTER)
            lineTo(FLAG_LEFT, FLAG_OUTER)
            closePath()
        }
        c.add(Area(upper))
        c.add(Area(lower))
        c.transform(AffineTransform(SCALE, 0.0, 0.0, SCALE, CENTRE_X, CENTRE_Y))
        c
    }

    /** The icon at [size] x [size] pixels. */
    fun render(size: Int): BufferedImage {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.scale(size / 1024.0, size / 1024.0)
        g.color = Color(BADGE, true)
        g.fill(square)
        g.color = Color.WHITE
        g.fill(logo)
        g.dispose()
        return image
    }

    /** The icon as PNG bytes at [size] x [size] pixels. */
    fun png(size: Int): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(render(size), "png", it) }.toByteArray()

    /**
     * Writes the icon for a packaged app: .icns (macOS), .ico (Windows) or .png
     * (Linux), chosen by [file]'s extension. Both containers hold PNG images.
     */
    fun writeFile(file: File) {
        val bytes = when (file.extension.lowercase()) {
            "icns" -> icns()
            "ico" -> ico()
            "png" -> png(512)
            else -> throw IllegalArgumentException("Unknown icon type: ${file.name}")
        }
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    /** Apple icon image: a big-endian "icns" header, then typed PNG entries. */
    private fun icns(): ByteArray {
        // ic11-ic14 and ic10 are the Retina (@2x) versions of 16, 32, 128, 256 and 512.
        // Not icp6: iconutil reads it as 48 pixels.
        val types = listOf(
            "icp4" to 16, "icp5" to 32, "ic07" to 128, "ic08" to 256, "ic09" to 512,
            "ic11" to 32, "ic12" to 64, "ic13" to 256, "ic14" to 512, "ic10" to 1024,
        )
        val entries = ByteArrayOutputStream()
        val out = DataOutputStream(entries)
        for ((type, size) in types) {
            val data = png(size)
            out.writeBytes(type)
            out.writeInt(8 + data.size)
            out.write(data)
        }
        val file = ByteArrayOutputStream()
        DataOutputStream(file).apply {
            writeBytes("icns")
            writeInt(8 + entries.size())
            write(entries.toByteArray())
        }
        return file.toByteArray()
    }

    /** Windows icon: a little-endian directory of PNG images (Vista and later). */
    private fun ico(): ByteArray {
        val images = listOf(16, 32, 48, 64, 128, 256).map { it to png(it) }
        val header = ByteBuffer.allocate(6 + 16 * images.size).order(ByteOrder.LITTLE_ENDIAN)
        header.putShort(0).putShort(1).putShort(images.size.toShort())
        var offset = header.capacity()
        for ((size, data) in images) {
            header.put((size % 256).toByte()).put((size % 256).toByte()) // 0 means 256
            header.put(0).put(0).putShort(1).putShort(32)
            header.putInt(data.size).putInt(offset)
            offset += data.size
        }
        return ByteArrayOutputStream().apply {
            write(header.array())
            for ((_, data) in images) write(data)
        }.toByteArray()
    }

    /** Window icons (title bar, Windows taskbar, Linux docks) and the macOS Dock icon. */
    fun install(frame: JFrame) {
        frame.iconImages = listOf(16, 32, 64, 128, 256).map(::render)
        try {
            val taskbar = Taskbar.getTaskbar()
            if (taskbar.isSupported(Taskbar.Feature.ICON_IMAGE)) taskbar.iconImage = render(512) as Image
        } catch (_: UnsupportedOperationException) {
            // No taskbar on this platform; window icons are enough.
        } catch (_: SecurityException) {
        }
    }
}
