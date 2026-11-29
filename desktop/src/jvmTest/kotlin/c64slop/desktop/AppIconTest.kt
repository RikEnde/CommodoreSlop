// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals

class AppIconTest {
    @Test
    fun drawsTheCommodoreLogoOnTheBadgesGrey() {
        val icon = AppIcon.render(1024)
        assertEquals(1024, icon.width)
        assertEquals(0, icon.getRGB(0, 0) ushr 24, "corners are transparent")
        // Points in units of the C's outer radius, from its centre.
        fun at(x: Double, y: Double) = icon.getRGB((AppIcon.CENTRE_X + x * AppIcon.SCALE).toInt(), (AppIcon.CENTRE_Y + y * AppIcon.SCALE).toInt())
        val white = 0xFFFFFFFF.toInt()
        assertEquals(white, at(-0.76, 0.0), "the C's left side")
        assertEquals(white, at(0.0, -0.76), "the C's top")
        assertEquals(AppIcon.BADGE, at(0.0, 0.0), "the C's hole")
        assertEquals(AppIcon.BADGE, at(0.6, -0.76), "the C cut off on the right")
        assertEquals(white, at(0.6, -0.24), "the upper flag")
        assertEquals(white, at(0.6, 0.24), "the lower flag")
        assertEquals(AppIcon.BADGE, at(0.6, 0.0), "the gap between the flags")
        assertEquals(AppIcon.BADGE, at(1.2, -0.1), "the slant at the flags' ends")
        File("build/icon").mkdirs()
        ImageIO.write(AppIcon.render(512), "png", File("build/icon/c64slop-512.png"))
    }
}
