package spicy.desktop

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import kotlin.math.roundToInt

/** Bilinear scaling for the opaque backdrop when Java2D has a software destination. */
internal class BackdropScaler {
    private var image: BufferedImage? = null
    private var horizontal: Samples? = null
    private var vertical: Samples? = null
    private var upper = IntArray(0)
    private var lower = IntArray(0)

    fun scale(source: BufferedImage, width: Int, height: Int): BufferedImage {
        val result = image?.takeIf { it.width == width && it.height == height }
            ?: BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also { image = it }
        val x = horizontal?.takeIf { it.matches(source.width, width) }
            ?: Samples(source.width, width).also {
                horizontal = it
                upper = IntArray(width)
                lower = IntArray(width)
            }
        val y = vertical?.takeIf { it.matches(source.height, height) }
            ?: Samples(source.height, height).also { vertical = it }
        val input = (source.raster.dataBuffer as DataBufferInt).data
        val output = (result.raster.dataBuffer as DataBufferInt).data
        var upperIndex = -1
        var lowerIndex = -1
        for (row in 0 until height) {
            val top = y.index[row]
            val bottom = (top + 1).coerceAtMost(source.height - 1)
            if (top == lowerIndex) {
                val oldUpper = upper
                upper = lower
                lower = oldUpper
                upperIndex = top
                lowerIndex = -1
            }
            if (top != upperIndex) {
                x.scaleRow(input, top * source.width, upper)
                upperIndex = top
            }
            if (bottom != lowerIndex) {
                x.scaleRow(input, bottom * source.width, lower)
                lowerIndex = bottom
            }
            val weight = y.weight[row]
            val offset = row * width
            for (column in 0 until width) {
                output[offset + column] = interpolate(upper[column], lower[column], weight)
            }
        }
        return result
    }

    private class Samples(private val source: Int, private val destination: Int) {
        val index = IntArray(destination)
        val weight = IntArray(destination)

        init {
            val scale = source.toDouble() / destination
            for (i in index.indices) {
                val sample = ((i + .5) * scale - .5).coerceIn(0.0, source - 1.0)
                index[i] = sample.toInt()
                weight[i] = ((sample - index[i]) * 256).roundToInt()
            }
        }

        fun matches(source: Int, destination: Int) = this.source == source && this.destination == destination

        fun scaleRow(input: IntArray, offset: Int, output: IntArray) {
            for (column in index.indices) {
                val left = index[column]
                val right = (left + 1).coerceAtMost(source - 1)
                output[column] = interpolate(input[offset + left], input[offset + right], weight[column])
            }
        }
    }

    private companion object {
        private const val RED_BLUE = 0xff00ff
        private const val GREEN = 0x00ff00

        // Eight-bit weights leave room to interpolate red and blue in separate packed lanes.
        fun interpolate(a: Int, b: Int, weight: Int): Int {
            val other = 256 - weight
            val redBlue = ((a and RED_BLUE) * other + (b and RED_BLUE) * weight + 0x800080) ushr 8
            val green = ((a and GREEN) * other + (b and GREEN) * weight + 0x008000) ushr 8
            return (redBlue and RED_BLUE) or (green and GREEN)
        }
    }
}
