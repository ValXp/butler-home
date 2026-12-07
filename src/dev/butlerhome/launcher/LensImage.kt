package dev.butlerhome.launcher

import android.graphics.Bitmap
import kotlin.math.roundToInt

/** The caller owns the sharp bitmap. Only the downscaled copy is used to prepare the blurs. */
internal class LensImage
private constructor(
    @JvmField val sharp: Bitmap,
    @JvmField val soft: Bitmap,
    @JvmField val frosted: Bitmap
) {
    companion object {
        @JvmStatic
        fun prepare(original: Bitmap, density: Float, screenWidth: Int): LensImage {
            val scale = minOf(1f, 512f / original.width, 1280f / original.height)
            val width = (original.width * scale).roundToInt().coerceAtLeast(1)
            val height = (original.height * scale).roundToInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(original, width, height, true)
            val pixels = IntArray(width * height)
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)

            val scaleToScreen = density * width / screenWidth.coerceAtLeast(1)
            val softRadius = (6 * scaleToScreen).roundToInt().coerceAtLeast(1)
            BoxBlur.blur(pixels, width, height, softRadius)
            val softBlurred = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)

            val deepRadius = (18 * scaleToScreen).roundToInt().coerceAtLeast(1)
            BoxBlur.blur(pixels, width, height, deepRadius)
            val deepBlurred = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)

            if (scaled !== original) scaled.recycle()
            return LensImage(original, softBlurred, deepBlurred)
        }
    }
}
