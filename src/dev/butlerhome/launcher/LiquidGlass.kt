package dev.butlerhome.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import kotlin.math.roundToInt

/** One wallpaper lens and one translucent fallback for every launcher surface. */
internal class LiquidGlass(
    context: Context,
    radius: Int,
    private val opacityControl: GlassControl,
    private val dock: Boolean
) : Drawable() {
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
    private val renderer = SampledLens()
    private val origin = IntArray(2)
    private var body: Shader? = null
    private var sheen: Shader? = null
    private var rim: Shader? = null
    private var opacity = 255
    private var frost = 55
    private var curvature = DEFAULT_CURVATURE
    private var blurred = false
    private var sampled: LensImage? = null
    private var screenW = 0
    private var screenH = 0
    private var previous: LensImage? = null
    private var oldRenderer: SampledLens? = null
    private var mix = 1f

    fun curvature(value: Int) {
        if (curvature == value) return
        curvature = value
        invalidateSelf()
    }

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

    fun material(value: Int, hasBlur: Boolean) {
        val amount = value.coerceIn(0, 100)
        if (frost == amount && blurred == hasBlur) return
        frost = amount
        blurred = hasBlur
        rebuild()
        invalidateSelf()
    }

    fun frost() = frost

    override fun onBoundsChange(bounds: Rect) = rebuild()

    private fun rebuild() {
        if (bounds.isEmpty) return
        lens.set(bounds)
        lens.inset(density * .75f, density * .75f)
        clip.reset()
        clip.addRoundRect(lens, corner, corner, Path.Direction.CW)
        val fraction = frost / 100f
        val alpha = (if (blurred) 18 + 50 * fraction else 30 + 100 * fraction).roundToInt()
        val tint = android.graphics.Color.rgb(
            (255 * tuning.fraction(GlassControl.RED)).roundToInt(),
            (255 * tuning.fraction(GlassControl.GREEN)).roundToInt(),
            (255 * tuning.fraction(GlassControl.BLUE)).roundToInt()
        )
        val surfaceScale = tuning[opacityControl].toFloat() / opacityControl.initial
        fun tinted(a: Int): Int {
            val strength = tuning.fraction(GlassControl.TINT) * 2
            val adjusted = if (strength <= 1) a * strength else a + (255 - a) * (strength - 1)
            return ((adjusted * surfaceScale).roundToInt().coerceIn(0, 255) shl 24) or
                (tint and 0xffffff)
        }
        body =
            LinearGradient(
                0f,
                lens.top,
                0f,
                lens.bottom,
                intArrayOf(tinted(alpha + 4), tinted(alpha), tinted(alpha + 8)),
                floatArrayOf(0f, .55f, 1f),
                Shader.TileMode.CLAMP
            )
        sheen =
            RadialGradient(
                lens.left + lens.width() * .12f,
                lens.top - lens.height() * .5f,
                maxOf(density, lens.width() * .8f),
                intArrayOf(0x22ffffff, 0x00ffffff),
                null,
                Shader.TileMode.CLAMP
            )
        val fade = (corner / lens.height()).coerceIn(0f, .5f) * .45f
        val horizontalEdges =
            LinearGradient(
                lens.left,
                lens.top,
                lens.left,
                lens.bottom,
                intArrayOf(0xdcffffff.toInt(), 0x00ffffff, 0x00ffffff, 0xafffffff.toInt()),
                floatArrayOf(0f, fade, 1f - fade, 1f),
                Shader.TileMode.CLAMP
            )
        rim = if (dock) {
            // Keep a short, quiet catch toward the upper left and lower right.
            val direction = LinearGradient(
                lens.left - lens.width() * .30f,
                lens.top,
                lens.left + lens.width() * .74f,
                lens.top,
                intArrayOf(0x05ffffff, 0x37ffffff, 0x05ffffff),
                floatArrayOf(0f, .5f, 1f),
                Shader.TileMode.CLAMP
            )
            direction.setLocalMatrix(
                Matrix().apply {
                    setSkew(.56f * lens.width() / lens.height(), 0f, lens.left, lens.top)
                }
            )
            ComposeShader(horizontalEdges, direction, PorterDuff.Mode.DST_IN)
        } else {
            horizontalEdges
        }
    }

    var darkenForText = false
    private val contrastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xaa101218.toInt() }

    override fun draw(canvas: Canvas) {
        drawMaterial(canvas)
        if (darkenForText) canvas.drawRoundRect(lens, corner, corner, contrastPaint)
    }

    private fun drawMaterial(canvas: Canvas) {
        if (body == null) return
        if (drawBackdrop(canvas)) return
        paint.alpha = opacity
        paint.style = Paint.Style.FILL
        paint.shader = body
        canvas.drawRoundRect(lens, corner, corner, paint)
        paint.alpha =
            (
                opacity * tuning[opacityControl].toFloat() / opacityControl.initial *
                    tuning.fraction(GlassControl.SHINE)
                ).roundToInt().coerceIn(0, 255)
        canvas.save()
        canvas.clipPath(clip)
        paint.shader = sheen
        canvas.drawRect(lens, paint)
        canvas.restore()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density * tuning[GlassControl.RIM] * if (dock) .65f else 1f
        paint.shader = rim
        canvas.drawRoundRect(lens, corner, corner, paint)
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
        val alpha = (opacity * tuning.fraction(opacityControl)).roundToInt()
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
            frost.toFloat(),
            curvature,
            density,
            origin[0].toFloat(),
            origin[1].toFloat(),
            screenW,
            screenH,
            alpha,
            tuning,
            dock
        )

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, corner)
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

    companion object {
        const val DEFAULT_CURVATURE = 35
    }
}
