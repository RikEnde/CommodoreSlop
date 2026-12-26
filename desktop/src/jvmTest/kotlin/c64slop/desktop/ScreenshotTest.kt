// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.VideoStandard
import c64slop.host.Options
import c64slop.host.Roms
import c64slop.host.runHeadless
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `--screenshot`: the part of the picture the window shows, for each standard. */
class ScreenshotTest {
    @Test
    fun showsTheBootScreenInTheShapeOfItsStandard() {
        val roms = Roms.load(null)
        val file = File.createTempFile("boot", ".png").apply { deleteOnExit() }
        for ((standard, height) in listOf(VideoStandard.PAL to 272, VideoStandard.NTSC to 222)) {
            saveScreenshot(runHeadless(roms, Options(screenshotFrames = 180, standard = standard)).machine, file)
            val image = ImageIO.read(file)
            assertEquals(384 to height, image.width to image.height, "$standard")
            // Light blue border, blue background: palette entries 14 and 6.
            val border = image.getRGB(4, 4) and 0xFFFFFF
            val background = image.getRGB(192, 110) and 0xFFFFFF
            assertTrue(border != background, "$standard: border %06X, background %06X".format(border, background))
        }
    }
}
