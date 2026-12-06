package dev.butlerhome.launcher

import android.content.Context
import android.content.res.Resources
import android.content.res.Resources.Theme
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Drawable.ConstantState
import android.util.Log

/** Rasterize the already-badged/masked launcher drawable away from view drawing. */
internal object IconArtwork {
    const val DRAWER_DP: Int = 48
    const val DOCK_DP: Int = 68 // Largest supported 200% dock icon.

    @JvmStatic
    fun reusable(state: ConstantState?): Boolean {
        return state is BitmapState && state.immutable
    }

    @JvmStatic
    fun sizeDp(state: ConstantState?): Int {
        return if (state is RasterState) state.dp else Int.MAX_VALUE
    }

    @JvmStatic
    fun raster(context: Context, source: Drawable, dp: Int, prepare: Boolean): ConstantState? {
        // Bitmap artwork is already cheap to draw; retain its original sampling.
        if (source is BitmapDrawable) {
            val bitmap = source.bitmap
            if (prepare) bitmap.prepareToDraw()
            return BitmapState(source.getConstantState(), !bitmap.isMutable)
        }
        val size = Style.dp(context, dp.toFloat())
        val density = context.resources.displayMetrics.densityDpi
        val buffer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        buffer.density = density
        try {
            val canvas = Canvas(buffer)
            var width = source.intrinsicWidth
            var height = source.intrinsicHeight
            if (width <= 0 || height <= 0) {
                width = size
                height = size
            }
            // Match ImageView FIT_CENTER: retain intrinsic bounds and transform
            // the canvas. Resizing adaptive/vector bounds changes their edge raster.
            source.setBounds(0, 0, width, height)
            val fit = Matrix()
            fit.setRectToRect(
                RectF(0f, 0f, width.toFloat(), height.toFloat()),
                RectF(0f, 0f, size.toFloat(), size.toFloat()),
                Matrix.ScaleToFit.CENTER,
            )
            canvas.concat(fit)
            source.draw(canvas)
            val pixels = buffer.copy(Bitmap.Config.ARGB_8888, false)
            if (prepare) pixels.prepareToDraw()
            return RasterState(BitmapDrawable(context.resources, pixels).constantState, dp)
        } catch (unsupported: RuntimeException) {
            // An unusual hardware-only drawable must not discard the whole catalog.
            Log.w("ButlerHome", "Icon raster fallback", unsupported)
            return source.constantState
        } finally {
            buffer.recycle()
        }
    }

    private open class BitmapState(val bitmap: ConstantState?, val immutable: Boolean) :
        ConstantState() {
        override fun newDrawable(): Drawable {
            return bitmap!!.newDrawable()
        }

        override fun newDrawable(resources: Resources?): Drawable {
            return bitmap!!.newDrawable(resources)
        }

        override fun newDrawable(resources: Resources?, theme: Theme?): Drawable {
            return bitmap!!.newDrawable(resources, theme)
        }

        override fun canApplyTheme(): Boolean {
            return bitmap!!.canApplyTheme()
        }

        override fun getChangingConfigurations(): Int {
            return bitmap!!.changingConfigurations
        }
    }

    private class RasterState(bitmap: ConstantState?, val dp: Int) : BitmapState(bitmap, true)
}
