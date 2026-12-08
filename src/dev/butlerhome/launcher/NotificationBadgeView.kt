package dev.butlerhome.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/** Renders an iOS-style red circular or capsule notification count badge on an icon corner. */
internal class NotificationBadgeView(context: Context, iconSizePx: Int) : View(context) {
    private val badgeHeightPx = badgeHeight(context, iconSizePx)
    private val horizontalPadPx = (badgeHeightPx * 0.30f).roundToInt()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = IOS_BADGE_RED
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = IOS_BADGE_TEXT
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = badgeHeightPx * 0.62f
        fontFeatureSettings = "tnum"
    }
    private val textBounds = Rect()
    private var label = ""

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        elevation = Style.dp(context, 2f).toFloat()
        outlineAmbientShadowColor = 0x55000000
        outlineSpotShadowColor = 0x66000000
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
        visibility = GONE
    }

    fun setCount(count: Int) {
        val next = NotificationBadgeCounter.formatCount(count)
        if (next == label && visibility == if (count > 0) VISIBLE else GONE) return
        label = next
        visibility = if (count > 0) VISIBLE else GONE
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (label.length <= 1) {
            badgeHeightPx
        } else {
            val textWidth = ceil(textPaint.measureText(label).toDouble()).toInt()
            max(badgeHeightPx, textWidth + horizontalPadPx * 2)
        }
        setMeasuredDimension(width, badgeHeightPx)
    }

    override fun onDraw(canvas: Canvas) {
        if (label.isEmpty()) return
        val radius = height / 2f
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, fillPaint)
        textPaint.getTextBounds(label, 0, label.length, textBounds)
        val x = width / 2f
        val y = height / 2f - textBounds.exactCenterY()
        canvas.drawText(label, x, y, textPaint)
    }

    companion object {
        private const val IOS_BADGE_RED = 0xFFFF3B30.toInt()
        private const val IOS_BADGE_TEXT = 0xFFFFFFFF.toInt()

        fun badgeHeight(context: Context, iconSizePx: Int): Int {
            val minPx = Style.dp(context, 15f)
            val maxPx = Style.dp(context, 26f)
            return (iconSizePx * 0.38f).roundToInt().coerceIn(minPx, maxPx)
        }

        fun attach(host: FrameLayout, iconSizePx: Int): NotificationBadgeView {
            val badge = NotificationBadgeView(host.context, iconSizePx)
            val overhang = badge.badgeHeightPx * 0.30f
            badge.translationX = overhang
            badge.translationY = -overhang
            host.addView(
                badge,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.END
                )
            )
            return badge
        }
    }
}
