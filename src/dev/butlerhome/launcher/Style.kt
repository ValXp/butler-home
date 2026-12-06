package dev.butlerhome.launcher

import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

internal object Style {
    const val INK = 0xfff6f6f8.toInt()
    const val MUTED = 0xffc6c6cd.toInt()
    const val ACCENT = 0xffbdd9ff.toInt()

    @JvmStatic
    fun dp(context: Context, value: Float) =
        Math.round(value * context.resources.displayMetrics.density)

    fun legible(label: TextView) {
        val density = label.resources.displayMetrics.density
        label.setShadowLayer(2 * density, 0f, density, android.graphics.Color.BLACK)
    }

    @JvmStatic
    fun text(context: Context, label: String?, size: Int, color: Int) =
        TextView(context).apply {
            text = label
            textSize = size.toFloat()
            setTextColor(color)
            legible(this)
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

    fun badge(context: Context) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(context, 16f).toFloat()
        setColor(0xdf303036.toInt())
    }

    fun dropOutline(context: Context) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(context, 12f).toFloat()
        setColor(0x18111111)
        setStroke(dp(context, 2f), ACCENT)
    }

    fun feedback() = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x35ffffff), null,
        android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)
    )

    @JvmStatic
    fun button(
        context: HomeActivity,
        glyph: String,
        label: String,
        material: Drawable = feedback(),
        action: Runnable,
    ) =
        text(context, glyph, 22, INK).apply {
            contentDescription = label
            gravity = Gravity.CENTER
            minWidth = dp(context, 48f)
            minHeight = dp(context, 48f)
            background = material
            setOnClickListener { action.run() }
        }

    @JvmStatic
    fun toast(context: Context, message: String?) =
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
