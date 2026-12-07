package dev.butlerhome.launcher

import android.graphics.Bitmap
import android.graphics.Picture
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.roundToInt

/** Providers can center a short card inside a much taller host. Measure the provider's own
 * drawing on transparent pixels, independently of the wallpaper, edit overlay and grid cell. */
internal class WidgetCorners(
    activity: HomeActivity,
    private val tile: FrameLayout,
    private val content: View,
    name: String,
    removeWidget: () -> Unit
) {
    private val hit = Style.dp(activity, 44f)
    private val diameter = Style.dp(activity, BADGE_RADIUS_DP * 2)
    private val arcSize = Style.dp(activity, 20f)
    private val remove = FrameLayout(activity)
    val resize = FrameLayout(activity)
    private val badge = Style.text(activity, "−", 17, Style.INK).apply {
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = activity.glass.surface(12)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val arc = ImageView(activity).apply {
        setImageResource(R.drawable.ic_widget_resize)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    init {
        tile.clipChildren = false
        tile.clipToPadding = false
        for (target in listOf(remove, resize)) {
            target.clipChildren = false
            target.clipToPadding = false
            target.isFocusable = true
            tile.addView(target, FrameLayout.LayoutParams(hit, hit))
        }
        remove.contentDescription = "Remove $name"
        remove.setOnClickListener { removeWidget() }
        remove.addView(badge, FrameLayout.LayoutParams(diameter, diameter))
        resize.contentDescription = "Resize $name"
        resize.addView(arc, FrameLayout.LayoutParams(arcSize, arcSize))
    }

    fun place() {
        if (content.width == 0 || content.height == 0) return
        val card = paintedBounds(content)
        card.offset(content.left, content.top)
        // Keep the whole badge reachable at the physical page edges. Inside the grid its
        // center sits on the card corner while the larger touch target stays on the tile.
        val x = (card.left - diameter / 2).coerceAtLeast(-tile.left)
        val y = (card.top - diameter / 2).coerceAtLeast(-tile.top)
        position(remove, badge, x, y)
        position(resize, arc, card.right - arcSize, card.bottom - arcSize)
    }

    private fun position(target: View, glyph: View, x: Int, y: Int) {
        target.x =
            (x - (hit - glyph.width) / 2).coerceIn(0, (tile.width - hit).coerceAtLeast(0)).toFloat()
        target.y =
            (y - (hit - glyph.height) / 2).coerceIn(
                0,
                (tile.height - hit).coerceAtLeast(0)
            ).toFloat()
        glyph.x = x - target.x
        glyph.y = y - target.y
    }

    private fun paintedBounds(view: View): Rect {
        // Capture only during edit layout. Picture can record hardware-backed provider images.
        val scale = minOf(1f, 320f / maxOf(view.width, view.height))
        val w = (view.width * scale).roundToInt().coerceAtLeast(1)
        val h = (view.height * scale).roundToInt().coerceAtLeast(1)
        val picture = Picture()
        val canvas = picture.beginRecording(w, h)
        canvas.scale(w.toFloat() / view.width, h.toFloat() / view.height)
        view.draw(canvas)
        picture.endRecording()
        val image = Bitmap.createBitmap(picture, w, h, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(w * h)
        try {
            image.getPixels(pixels, 0, w, 0, 0, w, h)
        } finally {
            image.recycle()
        }
        val region = Rect(w, h, 0, 0)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (pixels[y * w + x] ushr 24 < 32) continue
                region.left = minOf(region.left, x)
                region.top = minOf(region.top, y)
                region.right = maxOf(region.right, x + 1)
                region.bottom = maxOf(region.bottom, y + 1)
            }
        }
        if (region.isEmpty) return Rect(0, 0, view.width, view.height)
        return Rect(
            (region.left * view.width.toFloat() / w).roundToInt(),
            (region.top * view.height.toFloat() / h).roundToInt(),
            (region.right * view.width.toFloat() / w).roundToInt(),
            (region.bottom * view.height.toFloat() / h).roundToInt()
        )
    }
    companion object {
        const val BADGE_RADIUS_DP = 11f
    }
}
