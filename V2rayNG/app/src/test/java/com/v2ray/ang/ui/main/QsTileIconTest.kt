package com.v2ray.ang.ui.main

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * SaeidPG 2.4.9-Spg8: the Quick Settings tile icon (`ic_stat_saeidpg`) used to look noticeably
 * smaller than neighbouring Android QS tiles because its shield art filled only ~54% of the 24dp
 * height. It is now scaled to the standard 18–21dp optical size (content height ~83% of the 24dp
 * viewport, width ~72–75%) with clean margins and no clipped edge, in every density bucket.
 */
class QsTileIconTest {

    private fun resFile(relativeUnderSrcMain: String): File {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("missing resource $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    private data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int, val size: Int) {
        val widthRatio: Float get() = (right - left).toFloat() / size
        val heightRatio: Float get() = (bottom - top).toFloat() / size
    }

    private fun visibleBox(image: BufferedImage, threshold: Int = 8): Box {
        var left = image.width
        var top = image.height
        var right = 0
        var bottom = 0
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val alpha = (image.getRGB(x, y) ushr 24) and 0xFF
                if (alpha >= threshold) {
                    if (x < left) left = x
                    if (y < top) top = y
                    if (x + 1 > right) right = x + 1
                    if (y + 1 > bottom) bottom = y + 1
                }
            }
        }
        return Box(left, top, right, bottom, image.width)
    }

    @Test
    fun everyDensityBucketHasTheStandardSizeAndTheShieldFillMatchesAndroidQsTileOptics() {
        val expected = mapOf(
            "drawable-mdpi" to 24,
            "drawable-hdpi" to 36,
            "drawable-xhdpi" to 48,
            "drawable-xxhdpi" to 72,
            "drawable-xxxhdpi" to 96,
        )
        for ((dir, size) in expected) {
            val file = resFile("res/$dir/ic_stat_saeidpg.png")
            val image = ImageIO.read(file)
            assertEquals(size, image.width, "$dir icon width")
            assertEquals(size, image.height, "$dir icon height")
            val box = visibleBox(image)
            // Standard Android QS optical size: 18–21dp inside the 24dp viewport -> 75%..88% height.
            assertTrue(box.heightRatio in 0.75f..0.90f,
                "$dir shield height ${box.heightRatio * 24}dp must match standard QS icons (was ${box.heightRatio})")
            assertTrue(box.widthRatio in 0.62f..0.86f,
                "$dir shield width ${box.widthRatio * 24}dp must be optically sized (was ${box.widthRatio})")
            // No clipped edge: visible art keeps a clean margin in every direction.
            assertTrue(box.left > 0 && box.top > 0, "$dir shield must not touch the top/left edge")
            assertTrue(box.right < size && box.bottom < size, "$dir shield must not touch the bottom/right edge")
            // Monochrome white silhouette (Android tints notification/QS icons).
            var checked = 0
            for (y in 0 until image.height step 4) {
                for (x in 0 until image.width step 4) {
                    val argb = image.getRGB(x, y)
                    val alpha = (argb ushr 24) and 0xFF
                    if (alpha >= 128) {
                        val r = (argb shr 16) and 0xFF
                        val g = (argb shr 8) and 0xFF
                        val b = argb and 0xFF
                        assertTrue(r == g && g == b, "$dir icon must be a white/neutral silhouette")
                        checked++
                    }
                }
            }
            assertTrue(checked > 0, "$dir icon must not be empty")
        }
    }

    @Test
    fun qsTileUsesThatIconResource() {
        val tile = resFile("java/com/v2ray/ang/service/QSTileService.kt").readText()
        assertTrue(tile.contains("R.drawable.ic_stat_saeidpg"))
    }
}
