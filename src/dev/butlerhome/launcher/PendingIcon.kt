package dev.butlerhome.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import kotlin.math.min

/** Cheap cold-only artwork; keeps the saved app's geometry, name and tap target. */
internal class PendingIcon(context: Context, label: String) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val initial: String
    private val size = Style.dp(context, 68f)
    private var alpha = 255

    init {
        val text = label.trim { it <= ' ' }
        initial =
            if (text.isEmpty()) {
                "?"
            } else {
                String(Character.toChars(Character.toUpperCase(text.codePointAt(0))))
            }
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        paint.textAlign = Paint.Align.CENTER
    }

    override fun getIntrinsicWidth(): Int {
        return size
    }

    override fun getIntrinsicHeight(): Int {
        return size
    }

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        val side = min(bounds.width().toDouble(), bounds.height().toDouble()).toFloat()
        val box =
            RectF(
                bounds.exactCenterX() - side / 2,
                bounds.exactCenterY() - side / 2,
                bounds.exactCenterX() + side / 2,
                bounds.exactCenterY() + side / 2,
            )
        paint.color = -0xcbb6b4
        paint.alpha = alpha
        canvas.drawRoundRect(box, side * .23f, side * .23f, paint)
        paint.color = -0x181112
        paint.alpha = alpha
        paint.textSize = side * .48f
        canvas.drawText(
            initial,
            box.centerX(),
            box.centerY() - (paint.ascent() + paint.descent()) / 2,
            paint,
        )
    }

    override fun setAlpha(alpha: Int) {
        this.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        paint.setColorFilter(filter)
        invalidateSelf()
    }

    override fun getOpacity(): Int {
        return PixelFormat.TRANSLUCENT
    }
}
