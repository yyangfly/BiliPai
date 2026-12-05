package com.android.purebilibili.data.repository

import java.awt.Color
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentAvatarMatcherTest {
    @Test
    fun matchesASyntheticBlueWhaleMaidAndHerMirroredPortrait() {
        val pixels = portrait()
        assertTrue(AgentAvatarMatcher.matches(pixels, EDGE, EDGE))
        val mirrored = IntArray(pixels.size) { i -> pixels[i / EDGE * EDGE + EDGE - 1 - i % EDGE] }
        assertTrue(AgentAvatarMatcher.matches(mirrored, EDGE, EDGE))
    }

    @Test
    fun matchesATightBluePortraitWithSquareOrCircularEdges() {
        val palette = intArrayOf(0xCDD8EB, 0xA0AAC1, 0x8889B5, 0x626295, 0x334FA2, 0x1E3593)
        val swatches = listOf(
            "11111112101222",
            "11012222221022",
            "20122355422112",
            "02224555552220",
            "14244545454220",
            "34455545555341",
            "34554244255442",
            "35555533555552",
            "33353211235332",
            "13453222255541",
            "03553355345430",
            "00455533554111",
            "00045311352101",
            "00002212210110",
        )
        val square = IntArray(EDGE * EDGE) { index ->
            val x = (2 * (index % EDGE) + 1) * swatches.size / (2 * EDGE)
            val y = (2 * (index / EDGE) + 1) * swatches.size / (2 * EDGE)
            0xFF000000.toInt() or palette[swatches[y][x].digitToInt()]
        }
        val circular = IntArray(square.size) { index ->
            val x = 2 * (index % EDGE) + 1 - EDGE
            val y = 2 * (index / EDGE) + 1 - EDGE
            if (x * x + y * y <= EDGE * EDGE) square[index] else 0
        }
        assertTrue(AgentAvatarMatcher.matches(square, EDGE, EDGE))
        assertTrue(AgentAvatarMatcher.matches(circular, EDGE, EDGE))
    }

    @Test
    fun keepsSolidBlueAvatarsAndAnIdenticalPortraitWithADifferentPalette() {
        val silhouette = draw {
            ellipse(0x283A76, 15, 11, 52, 53)
        }
        assertFalse(AgentAvatarMatcher.matches(silhouette, EDGE, EDGE))
        val recolored = portrait().map { pixel ->
            val blue = pixel and 255
            val red = pixel ushr 16 and 255
            if (blue - red > 15) (pixel and 0xFF00FF00.toInt()) or (blue shl 16) or red else pixel
        }.toIntArray()
        assertFalse(AgentAvatarMatcher.matches(recolored, EDGE, EDGE))
    }

    @Test
    fun keepsUnavailableAndUnsupportedImages() {
        assertFalse(AgentAvatarMatcher.matches(IntArray(0), 0, 0))
        assertFalse(AgentAvatarMatcher.matches(IntArray(16), 4, 4))
        assertFalse(AgentAvatarMatcher.matches(IntArray(0), EDGE, EDGE))
        assertFalse(AgentAvatarMatcher.matches(IntArray(EDGE * EDGE), EDGE, EDGE))
    }

    private fun portrait() = draw {
        ellipse(0x313B56, 12, 5, 54, 52)
        ellipse(0xDFE1E7, 13, 6, 52, 50)
        for ((x, y) in listOf(14 to 25, 19 to 15, 26 to 9, 34 to 6, 42 to 6, 50 to 8, 58 to 14, 63 to 24)) {
            ellipse(0xB2AFBC, x - 3, y - 4, 8, 12)
            ellipse(0xF3F3F5, x - 2, y - 3, 6, 10)
        }
        polygon(
            0x394E91, 28 to 20, 17 to 26, 13 to 44, 5 to 51, 17 to 50, 15 to 72, 23 to 79, 54 to 76,
            67 to 68, 64 to 45, 75 to 47, 66 to 38, 61 to 22, 54 to 14, 39 to 11,
        )
        ellipse(0xFFE1CF, 24, 31, 30, 33)
        polygon(0x405799, 21 to 45, 29 to 40, 43 to 29, 48 to 45, 59 to 50, 58 to 30, 49 to 18, 34 to 16, 22 to 26)
        polygon(0x5173B2, 19 to 46, 17 to 65, 24 to 75, 31 to 78, 27 to 67, 24 to 57)
        polygon(0x5173B2, 56 to 44, 60 to 67, 56 to 75, 49 to 79, 50 to 65)
        ellipse(0x27395B, 30, 47, 4, 7)
        ellipse(0x27395B, 44, 47, 4, 7)
        color = Color(0xB96D69)
        drawArc(35, 53, 8, 7, 180, 180)
    }

    private fun draw(block: Graphics2D.() -> Unit): IntArray {
        val image = BufferedImage(EDGE, EDGE, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = Color(0xFAFAFB)
            graphics.fillRect(0, 0, EDGE, EDGE)
            graphics.block()
        } finally {
            graphics.dispose()
        }
        return image.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE)
    }

    private fun Graphics2D.ellipse(rgb: Int, x: Int, y: Int, width: Int, height: Int) {
        color = Color(rgb)
        fillOval(x, y, width, height)
    }

    private fun Graphics2D.polygon(rgb: Int, vararg points: Pair<Int, Int>) {
        color = Color(rgb)
        fillPolygon(points.map { it.first }.toIntArray(), points.map { it.second }.toIntArray(), points.size)
    }

    companion object {
        private const val EDGE = AgentAvatarMatcher.MAX_EDGE
    }
}
