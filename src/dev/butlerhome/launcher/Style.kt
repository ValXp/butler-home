package dev.butlerhome.launcher

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

internal object Style {
    const val INK = 0xfff6f6f8.toInt()
    const val MUTED = 0xffc6c6cd.toInt()
    const val ACCENT = 0xffbdd9ff.toInt()
    const val CARD = 0xd5393a40.toInt()

    @JvmStatic
    fun dp(context: Context, value: Float) =
        Math.round(value * context.resources.displayMetrics.density)

    @JvmStatic
    fun shape(context: Context, color: Int, radius: Int) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radius.toFloat()).toFloat()
        }

    @JvmStatic
    fun text(context: Context, label: String?, size: Int, color: Int) =
        TextView(context).apply {
            text = label
            textSize = size.toFloat()
            setTextColor(color)
            fontFeatureSettings = "kern"
        }

    @JvmStatic
    fun title(context: Context, label: String?, size: Int) =
        text(context, label, size, INK).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    @JvmStatic
    fun col(context: Context) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    @JvmStatic
    fun row(context: Context) = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }

    @JvmStatic
    fun pad(view: View, padding: Int) {
        val pixels = dp(view.context, padding.toFloat())
        view.setPadding(pixels, pixels, pixels, pixels)
    }

    @JvmStatic
    fun gap(parent: LinearLayout, height: Int) {
        val context = parent.context
        parent.addView(View(context), LinearLayout.LayoutParams(1, dp(context, height.toFloat())))
    }

    @JvmStatic
    fun button(context: Context, glyph: String, label: String, action: Runnable) =
        text(context, glyph, 22, INK).apply {
            contentDescription = label
            gravity = Gravity.CENTER
            minWidth = dp(context, 48f)
            minHeight = dp(context, 48f)
            background =
                if (context is HomeActivity) {
                    context.glass.surface(24, LiquidGlass.CONTROL)
                } else {
                    shape(context, CARD, 24)
                }
            setOnClickListener { action.run() }
        }

    @JvmStatic
    fun toast(context: Context, message: String?) =
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
