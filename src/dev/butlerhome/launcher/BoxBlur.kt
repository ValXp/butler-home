package dev.butlerhome.launcher

/** Three separable box-blur passes, prepared once per backdrop and never during a draw. */
internal object BoxBlur {
    @JvmStatic
    fun blur(pixels: IntArray, width: Int, height: Int, radius: Int) {
        if (radius < 1) return
        val scratch = IntArray(pixels.size)
        repeat(3) {
            blurLines(pixels, scratch, height, width, width, 1, radius)
            blurLines(scratch, pixels, width, height, 1, width, radius)
        }
    }

    private fun blurLines(
        input: IntArray,
        output: IntArray,
        lines: Int,
        length: Int,
        lineStride: Int,
        pixelStride: Int,
        radius: Int
    ) {
        val windowSize = 2 * radius + 1
        for (line in 0 until lines) {
            val base = line * lineStride
            var alpha = 0L
            var red = 0L
            var green = 0L
            var blue = 0L
            for (offset in -radius..radius) {
                val color = input[base + offset.coerceIn(0, length - 1) * pixelStride]
                alpha += color ushr 24
                red += color ushr 16 and 255
                green += color ushr 8 and 255
                blue += color and 255
            }
            for (position in 0 until length) {
                output[base + position * pixelStride] =
                    (((alpha + radius) / windowSize).toInt() shl 24) or
                    (((red + radius) / windowSize).toInt() shl 16) or
                    (((green + radius) / windowSize).toInt() shl 8) or
                    ((blue + radius) / windowSize).toInt()
                val leaving = input[base + (position - radius).coerceAtLeast(0) * pixelStride]
                val entering =
                    input[base + (position + radius + 1).coerceAtMost(length - 1) * pixelStride]
                alpha += (entering ushr 24) - (leaving ushr 24)
                red += (entering ushr 16 and 255) - (leaving ushr 16 and 255)
                green += (entering ushr 8 and 255) - (leaving ushr 8 and 255)
                blue += (entering and 255) - (leaving and 255)
            }
        }
    }
}
