package dev.butlerhome.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/** One continuous touch target for both tapping a letter and scrubbing through the drawer. */
internal class AlphabetRail(
    context: Context,
    private val jump: Scrub,
    @JvmField val release: Runnable
) : View(context) {
    fun interface Scrub {
        fun position(slot: Int, coordinate: Float, y: Float, tap: Boolean): Int
    }

    @JvmField var cancel = Runnable { Unit }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var selected = -1
    private var downSlot = 0
    private var downY = 0f
    private var dragging = false

    init {
        contentDescription = "Alphabet, tap a letter or slide to scroll"
        isFocusable = true
    }

    override fun onDraw(canvas: Canvas) {
        val slot = height.toFloat() / LETTERS.length
        val density = resources.displayMetrics.density
        val x = (width - Style.dp(context, 46f)).toFloat()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = minOf(Style.dp(context, 10f).toFloat(), slot * .9f)
        paint.setShadowLayer(density, 0f, density * .5f, context.getColor(R.color.glass_shadow))
        val baseline = slot * .5f - (paint.ascent() + paint.descent()) * .5f
        for (i in LETTERS.indices) {
            paint.color =
                context.getColor(if (i == selected) R.color.glass_ink else R.color.glass_muted)
            canvas.drawText(LETTERS, i, i + 1, x, baseline + i * slot, paint)
        }
    }

    private fun select(index: Int) {
        if (selected != index) {
            selected = index
            invalidate()
        }
    }

    private fun drag(y: Float) {
        val coordinate = y * LETTERS.length / height.coerceAtLeast(1) - .5f
        select(jump.position(downSlot, coordinate, y, false))
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true)
                downY = y
                downSlot =
                    (y * LETTERS.length / height.coerceAtLeast(1)).toInt().coerceIn(LETTERS.indices)
                dragging = false
                select(downSlot)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(y - downY) > touchSlop) dragging = true
                if (dragging) drag(y)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging || abs(y - downY) > touchSlop) {
                    drag(y)
                } else {
                    jump.position(downSlot, downSlot.toFloat(), downY, true)
                    performClick()
                }
                release.run()
            }

            MotionEvent.ACTION_CANCEL -> cancel.run()

            else -> return true
        }
        parent.requestDisallowInterceptTouchEvent(false)
        select(-1)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    companion object {
        const val LETTERS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"

        @JvmField val LABELS = Array(LETTERS.length) { LETTERS.substring(it, it + 1) }
    }
}
