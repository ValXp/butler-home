package dev.butlerhome.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** Holds the screen crop steady while the keyboard resizes the window. */
internal class WallpaperScene(@JvmField val bitmap: Bitmap, width: Int, height: Int) : Drawable() {
    @JvmField val screen = RectF(0f, 0f, width.toFloat(), height.toFloat())

    @JvmField val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    @JvmField var previous: Bitmap? = null

    @JvmField var mix = 255

    override fun draw(canvas: Canvas) {
        previous?.let { background ->
            paint.alpha = 255
            canvas.drawBitmap(background, null, screen, paint)
        }
        paint.alpha = mix
        canvas.drawBitmap(bitmap, null, screen, paint)
    }

    override fun setAlpha(alpha: Int) {
        mix = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Required by Drawable on older Android versions")
    override fun getOpacity() = PixelFormat.OPAQUE
}
