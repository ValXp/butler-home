package dev.butlerhome.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import kotlin.math.roundToInt

/** One wallpaper lens and one translucent fallback for every launcher surface. */
internal class LiquidGlass(context: Context, radius: Int) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val baseCorner = radius * density
    private var tuning = GlassTuning()
    private val corner
        get() = baseCorner * tuning.fraction(GlassControl.ROUNDNESS)

    fun tune(value: GlassTuning) {
        if (tuning === value) return
        tuning = value
        rebuild()
        invalidateSelf()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lens = RectF()
    private val clip = Path()
    private val outlinePath = Path()
    private val outlineTransform = Matrix()
    private val renderer = SampledLens()
    private val origin = IntArray(2)
    private var body: Shader? = null
    private var sheen: Shader? = null
    private var rim: Shader? = null
    private var opacity = 255
    private var sampled: LensImage? = null
    private var screenW = 0
    private var screenH = 0
    private var previous: LensImage? = null
    private var oldRenderer: SampledLens? = null
    private var mix = 1f

    fun fadeFrom(old: LensImage?, progress: Float) {
        previous = old
        mix = progress
        if (old == null) oldRenderer = null
        invalidateSelf()
    }

    fun backdrop(image: LensImage?, width: Int, height: Int) {
        sampled = image
        screenW = width
        screenH = height
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) = rebuild()

    private fun rebuild() {
        if (bounds.isEmpty) return
        lens.set(bounds)
        lens.inset(density * .38f, density * .38f)
        clip.reset()
        val radius = minOf(corner, lens.width() / 2f, lens.height() / 2f).coerceAtLeast(0f)
        val handle = radius * .685f
        val l = lens.left
        val t = lens.top
        val r = lens.right
        val b = lens.bottom
        clip.moveTo(l + radius, t)
        clip.lineTo(r - radius, t)
        clip.cubicTo(r - radius + handle, t, r, t + radius - handle, r, t + radius)
        clip.lineTo(r, b - radius)
        clip.cubicTo(r, b - radius + handle, r - radius + handle, b, r - radius, b)
        clip.lineTo(l + radius, b)
        clip.cubicTo(l + radius - handle, b, l, b - radius + handle, l, b - radius)
        clip.lineTo(l, t + radius)
        clip.cubicTo(l, t + radius - handle, l + radius - handle, t, l + radius, t)
        clip.close()
        // The background shader antialiases its edge. Clip child views to the
        // outer bounds so that hardware clipping does not multiply that coverage.
        outlineTransform.setRectToRect(lens, RectF(bounds), Matrix.ScaleToFit.FILL)
        clip.transform(outlineTransform, outlinePath)
        val tint = android.graphics.Color.rgb(
            (255 * tuning.fraction(GlassControl.RED)).roundToInt(),
            (255 * tuning.fraction(GlassControl.GREEN)).roundToInt(),
            (255 * tuning.fraction(GlassControl.BLUE)).roundToInt()
        )
        val surfaceScale = tuning.fraction(GlassControl.OPACITY)
        val baseAlpha = (255 * tuning.fraction(GlassControl.TINT) * surfaceScale)
            .roundToInt().coerceIn(22, 220)
        fun tinted(delta: Int): Int =
            ((baseAlpha + delta).coerceIn(0, 255) shl 24) or (tint and 0xffffff)
        body =
            LinearGradient(
                0f,
                lens.top,
                0f,
                lens.bottom,
                intArrayOf(tinted(12), tinted(0), tinted(6)),
                floatArrayOf(0f, .55f, 1f),
                Shader.TileMode.CLAMP
            )
        sheen =
            RadialGradient(
                lens.left + lens.width() * .16f,
                lens.top - lens.height() * .45f,
                maxOf(density, lens.width() * .85f),
                intArrayOf(0x28ffffff, 0x00ffffff),
                null,
                Shader.TileMode.CLAMP
            )
        // Subtle 360-degree diagonal specular hairline matching the AGSL shader.
        rim =
            LinearGradient(
                lens.left,
                lens.top,
                lens.right,
                lens.bottom,
                intArrayOf(0x64f2f7ff, 0x24f2f7ff, 0x1ef2f7ff, 0x4cf2f7ff),
                floatArrayOf(0f, .35f, .68f, 1f),
                Shader.TileMode.CLAMP
            )
    }

    override fun draw(canvas: Canvas) {
        if (body == null) return
        if (drawBackdrop(canvas)) return
        paint.alpha = opacity
        paint.style = Paint.Style.FILL
        paint.shader = body
        canvas.drawPath(clip, paint)
        paint.alpha =
            (
                opacity * tuning.fraction(GlassControl.OPACITY) *
                    tuning.fraction(GlassControl.SHINE)
                ).roundToInt().coerceIn(0, 255)
        canvas.save()
        canvas.clipPath(clip)
        paint.shader = sheen
        canvas.drawRect(lens, paint)
        canvas.restore()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * maxOf(1.1f, tuning[GlassControl.RIM] * 1.1f)
        paint.shader = rim
        canvas.drawPath(clip, paint)
        paint.shader = null
    }

    private fun drawBackdrop(canvas: Canvas): Boolean {
        val current = sampled ?: return false
        var target = callback
        var depth = 0
        while (target is Drawable && depth < 8) {
            target = target.callback
            depth++
        }
        if (target !is View) return false
        target.getLocationOnScreen(origin)
        val alpha = (opacity * tuning.fraction(GlassControl.OPACITY)).roundToInt()
        val old = previous
        if (
            old != null && mix < 1f && canvas.isHardwareAccelerated && Build.VERSION.SDK_INT >= 33
        ) {
            val oldLens = oldRenderer ?: SampledLens().also { oldRenderer = it }
            val layer = canvas.saveLayerAlpha(lens, alpha)
            drawImage(canvas, oldLens, old, 255)
            drawImage(canvas, renderer, current, (255 * mix).roundToInt())
            canvas.restoreToCount(layer)
            return true
        }
        return drawImage(canvas, renderer, current, alpha)
    }

    private fun drawImage(canvas: Canvas, optics: SampledLens, image: LensImage, alpha: Int) =
        optics.draw(
            canvas,
            image,
            lens,
            corner,
            density,
            origin[0].toFloat(),
            origin[1].toFloat(),
            screenW,
            screenH,
            alpha,
            tuning
        )

    override fun getOutline(outline: Outline) {
        if (Build.VERSION.SDK_INT < 33) {
            outline.setRoundRect(bounds, corner)
        } else if (outlinePath.isEmpty) {
            outline.setEmpty()
        } else {
            outline.setPath(outlinePath)
        }
        outline.alpha = 1f
    }

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Required by Drawable on older Android versions")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
