package dev.butlerhome.launcher

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

internal object Style {
    const val INK = 0xfff8f8fa.toInt()
    const val MUTED = 0xffc8cbd2.toInt()
    const val ACCENT = 0xff64b5ff.toInt()
    private const val DARK_INK = 0xff111318.toInt()
    private const val DARK_MUTED = 0xff33363c.toInt()
    private const val LIGHT_ACCENT = 0xff007aff.toInt()
    private const val DARK_SHADOW = 0x88000000.toInt()
    private const val LIGHT_SHADOW = 0x55ffffff.toInt()

    @JvmField var lightInkOnClear: Boolean = false

    @JvmStatic
    fun dp(context: Context, value: Float) =
        Math.round(value * context.resources.displayMetrics.density)

    fun isDark(context: Context) = context.resources.configuration.uiMode and
        Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    fun useLightInk(context: Context) = isDark(context) || lightInkOnClear

    fun ink(context: Context, color: Int): Int = when (color) {
        INK, DARK_INK -> if (useLightInk(context)) INK else DARK_INK
        MUTED, DARK_MUTED -> if (useLightInk(context)) MUTED else DARK_MUTED
        else -> color
    }

    fun shadow(context: Context): Int = if (useLightInk(context)) DARK_SHADOW else LIGHT_SHADOW

    fun accent(context: Context): Int = if (useLightInk(context)) ACCENT else LIGHT_ACCENT

    fun refreshInk(view: View) {
        if (view is android.appwidget.AppWidgetHostView) return
        when (view) {
            is TextView -> {
                val color = ink(view.context, view.currentTextColor)
                if (color != view.currentTextColor) view.setTextColor(color)
                if (view.hint !=
                    null
                ) {
                    view.setHintTextColor(ink(view.context, view.currentHintTextColor))
                }
                legible(view)
                if (view.compoundDrawableTintList != null) {
                    view.compoundDrawableTintList =
                        android.content.res.ColorStateList.valueOf(view.currentTextColor)
                }
            }

            is android.widget.SeekBar -> sliderColors(view)

            is android.widget.NumberPicker -> view.textColor = ink(view.context, INK)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                refreshInk(view.getChildAt(i))
            }
        }
        view.invalidate()
    }

    fun sliderColors(slider: android.widget.SeekBar) {
        slider.thumbTintList = android.content.res.ColorStateList.valueOf(ink(slider.context, INK))
        slider.progressTintList = android.content.res.ColorStateList.valueOf(accent(slider.context))
    }

    fun legible(label: TextView) {
        val density = label.resources.displayMetrics.density
        label.setShadowLayer(2 * density, 0f, density, shadow(label.context))
    }

    @JvmStatic
    fun text(context: Context, label: String?, size: Int, color: Int) = TextView(context).apply {
        text = label
        textSize = size.toFloat()
        setTextColor(ink(context, color))
        legible(this)
        fontFeatureSettings = "kern"
    }

    @JvmStatic
    fun title(context: Context, label: String?, size: Int) = text(context, label, size, INK).apply {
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

    fun badge(context: HomeActivity) = context.glass.surface(16)

    fun dropOutline(context: Context) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = dp(context, 12f).toFloat()
        setColor(0x18111111)
        setStroke(dp(context, 2f), ACCENT)
    }

    fun feedback() = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x35ffffff),
        null,
        android.graphics.drawable.ColorDrawable(android.graphics.Color.WHITE)
    )

    @JvmStatic
    fun button(
        context: HomeActivity,
        glyph: String,
        label: String,
        material: Drawable = feedback(),
        action: Runnable
    ) = text(context, glyph, 22, INK).apply {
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
