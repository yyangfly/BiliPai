package com.android.purebilibili.data.repository

import kotlin.math.abs
import kotlin.math.roundToInt

/** Matches the blue whale maid motif in an already downsampled ARGB avatar. */
object AgentAvatarMatcher {
    const val MAX_EDGE = 80

    private const val GRID = 7
    private const val CHANNELS = 5
    private const val BLUE = 0
    private const val PALE = 1
    private const val SKIN = 2
    private const val NAVY = 3
    private const val LACE_EDGE = 4
    private const val BLUE_TEXTURE = 5
    private const val FEATURE_PLANES = CHANNELS + 1
    private const val MIN_WINDOW = GRID * 2
    private val scales = floatArrayOf(.30f, .36f, .44f, .53f, .63f, .74f, .86f, 1f)
    private val aspects = floatArrayOf(.92f, 1f, 1.08f)
    private val portraitScales = floatArrayOf(.78f, .86f, .94f, 1f)
    private val portraitAspects = floatArrayOf(1f)
    private val channelWeights = floatArrayOf(1.70f, .78f, 1.25f, .29f, .61f)
    private val patterns by lazy { agentAvatarPatterns.map(::prepare) }

    fun matches(pixels: IntArray, width: Int, height: Int): Boolean {
        if (width !in MIN_WINDOW..MAX_EDGE || height !in MIN_WINDOW..MAX_EDGE || pixels.size != width * height) {
            return false
        }
        val image = FeatureImage(pixels, width, height)
        if (image.region(BLUE, 0, 0, width, height) < .016f) return false
        return patterns.any { matchesPattern(image, it) }
    }

    private class Pattern(
        val heightToWidth: Float,
        val scales: FloatArray,
        val aspects: FloatArray,
        val values: FloatArray,
        val mirroredValues: FloatArray,
        val weights: FloatArray,
        val mirroredWeights: FloatArray,
        val minimumFeatures: FloatArray,
        val maxCost: Float,
    )

    private fun prepare(pattern: AgentAvatarPattern): Pattern {
        val values = pattern.features.map { it.digitToInt(16) / 15f }.toFloatArray()
        val weights = FloatArray(GRID * GRID) { cell ->
            val start = cell * CHANNELS
            val weight = maxOf(.24f, values[start + BLUE], values[start + SKIN], .7f * values[start + PALE])
            if (pattern.closePortrait) {
                // A circular avatar can have transparent corners, a background, or an app badge.
                val x = cell % GRID - GRID / 2
                val y = cell / GRID - GRID / 2
                weight * ((13f - x * x - y * y) / 5f).coerceIn(0f, 1f)
            } else weight
        }
        val means = FloatArray(CHANNELS) { channel ->
            (0 until GRID * GRID).sumOf { values[it * CHANNELS + channel].toDouble() }.toFloat() / (GRID * GRID)
        }
        val minimumSkin = if (means[SKIN] >= .025f) .37f * means[SKIN] else 0f
        fun mirroredCell(cell: Int) = cell / GRID * GRID + GRID - 1 - cell % GRID
        return Pattern(
            pattern.heightToWidth,
            if (pattern.closePortrait) portraitScales else scales,
            if (pattern.closePortrait) portraitAspects else aspects,
            values,
            FloatArray(values.size) { values[mirroredCell(it / CHANNELS) * CHANNELS + it % CHANNELS] },
            weights,
            FloatArray(weights.size) { weights[mirroredCell(it)] },
            floatArrayOf(maxOf(.075f, .32f * means[BLUE]), .33f * means[PALE], minimumSkin, 0f, .25f * means[LACE_EDGE]),
            pattern.maxDistance * weights.sum() * channelWeights.sum(),
        )
    }

    private fun matchesPattern(image: FeatureImage, pattern: Pattern): Boolean {
        val widthLimit = minOf(image.width, (image.height / pattern.heightToWidth).roundToInt())
        var previousWidth = 0
        for (scale in pattern.scales) {
            val width = (widthLimit * scale).roundToInt()
            if (width < MIN_WINDOW || width == previousWidth) continue
            previousWidth = width
            val xOffsets = cellOffsets(width)
            val step = maxOf(2, width / 13)
            for (aspect in pattern.aspects) {
                val height = (width * pattern.heightToWidth * aspect).roundToInt()
                if (height !in MIN_WINDOW..image.height) continue
                val yOffsets = cellOffsets(height)
                val lastX = image.width - width
                val lastY = image.height - height
                var y = 0
                while (true) {
                    var x = 0
                    while (true) {
                        if (hasFeatures(image, pattern, x, y, width, height) &&
                            matchesWindow(image, pattern, x, y, xOffsets, yOffsets)
                        ) return true
                        if (x == lastX) break
                        x = minOf(x + step, lastX)
                    }
                    if (y == lastY) break
                    y = minOf(y + step, lastY)
                }
            }
        }
        return false
    }

    private fun cellOffsets(length: Int) = IntArray(GRID + 1) { (it * length + GRID / 2) / GRID }

    private fun hasFeatures(image: FeatureImage, pattern: Pattern, x: Int, y: Int, width: Int, height: Int): Boolean {
        for (channel in 0 until CHANNELS) {
            val minimum = pattern.minimumFeatures[channel]
            if (minimum > 0f && image.region(channel, x, y, x + width, y + height) < minimum) return false
        }
        // A plain blue silhouette can resemble the back view at a coarse grid resolution.
        return image.region(
            BLUE_TEXTURE, x + width * 2 / GRID, y + height * 2 / GRID,
            x + width * 5 / GRID, y + height * 5 / GRID,
        ) >= .020f
    }

    private fun matchesWindow(
        image: FeatureImage,
        pattern: Pattern,
        x: Int,
        y: Int,
        xOffsets: IntArray,
        yOffsets: IntArray,
    ): Boolean {
        var cost = 0f
        var mirroredCost = 0f
        for (row in 0 until GRID) {
            for (column in 0 until GRID) {
                val cell = row * GRID + column
                for (channel in 0 until CHANNELS) {
                    val observed = image.region(
                        channel, x + xOffsets[column], y + yOffsets[row],
                        x + xOffsets[column + 1], y + yOffsets[row + 1],
                    )
                    val index = cell * CHANNELS + channel
                    val weight = channelWeights[channel]
                    cost += abs(observed - pattern.values[index]) * weight * pattern.weights[cell]
                    mirroredCost += abs(observed - pattern.mirroredValues[index]) * weight * pattern.mirroredWeights[cell]
                }
                if (cost > pattern.maxCost && mirroredCost > pattern.maxCost) return false
            }
        }
        return cost <= pattern.maxCost || mirroredCost <= pattern.maxCost
    }

    /** Integral images make a region comparison independent of its pixel count. */
    private class FeatureImage(pixels: IntArray, val width: Int, val height: Int) {
        private val stride = width + 1
        private val sums = Array(FEATURE_PLANES) { FloatArray(stride * (height + 1)) }

        init {
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val pixel = pixels[y * width + x]
                    val alpha = (pixel ushr 24) / 255f
                    val red = pixel shr 16 and 255
                    val green = pixel shr 8 and 255
                    val blue = pixel and 255
                    val min = minOf(red, green, blue)
                    val max = maxOf(red, green, blue)
                    val hair = unit(blue - red - 9, 43) * unit(blue - green + 12, 27) * unit(blue - 37, 36)
                    val pale = unit(min - 146, 78) * unit(38 - max + min, 27)
                    val skin = unit(red - green - 5, 18) * unit(red - blue - 11, 26) * unit(red - 130, 66) *
                        unit(94 - red + blue, 36) * unit(blue - 80, 54)
                    val horizontal = luminance(pixels[y * width + minOf(x + 1, width - 1)]) -
                        luminance(pixels[y * width + maxOf(x - 1, 0)])
                    val vertical = luminance(pixels[minOf(y + 1, height - 1) * width + x]) -
                        luminance(pixels[maxOf(y - 1, 0) * width + x])
                    val edge = unit(abs(horizontal) + abs(vertical), 95)
                    val index = (y + 1) * stride + x + 1
                    add(BLUE, index, hair * alpha)
                    add(PALE, index, pale * alpha)
                    add(SKIN, index, skin * alpha)
                    add(NAVY, index, hair * unit(157 - red, 81) * alpha)
                    add(LACE_EDGE, index, pale * edge * alpha)
                    add(BLUE_TEXTURE, index, hair * edge * alpha)
                }
            }
        }

        private fun add(channel: Int, index: Int, value: Float) {
            val integral = sums[channel]
            integral[index] = value + integral[index - 1] + integral[index - stride] - integral[index - stride - 1]
        }

        fun region(channel: Int, left: Int, top: Int, right: Int, bottom: Int): Float {
            val integral = sums[channel]
            val upper = top * stride
            val lower = bottom * stride
            val total = integral[lower + right] - integral[upper + right] - integral[lower + left] + integral[upper + left]
            return total / ((bottom - top) * (right - left))
        }

        private fun luminance(pixel: Int) = ((pixel shr 16 and 255) + 2 * (pixel shr 8 and 255) + (pixel and 255)) / 4

        private fun unit(value: Int, scale: Int) = (value.toFloat() / scale).coerceIn(0f, 1f)
    }
}
