package dev.butlerhome.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import kotlin.math.roundToInt

/** Stored values use the units shown by the appearance editor and backup document. */
internal enum class GlassControl(
    val key: String,
    val label: String,
    val initial: Int,
    val maximum: Int = 100,
    val unit: String = "%"
) {
    FROST("frost", "Frostiness", 55),
    CURVATURE("curvature", "Curvature", 35),
    DEPTH("bevelWidth", "Refraction width", 40, 160, " dp"),
    ROUNDNESS("cornerScale", "Corner roundness", 100, 200),
    DISPERSION("dispersion", "Color separation", 20),
    ZOOM("lensZoom", "Wallpaper magnification", 100, 200),
    BRIGHTNESS("lensBrightness", "Wallpaper brightness", 100, 200),
    SATURATION("lensSaturation", "Wallpaper saturation", 100, 200),
    TINT("tintStrength", "Tint strength", 50),
    RED("tintRed", "Red tint", 91),
    GREEN("tintGreen", "Green tint", 94),
    BLUE("tintBlue", "Blue tint", 97),
    SHINE("highlightStrength", "Highlight strength", 20),
    ANGLE("lightAngle", "Light direction", 225, 359, "°"),
    AMBIENT("ambientLight", "Ambient highlight", 30),
    FILL("fillLight", "Opposite-edge highlight", 60),
    RIM("rimWidth", "Highlight line width", 1, 12, " dp"),
    GLOW("glowStrength", "Inner glow strength", 45),
    GLOW_WIDTH("glowWidth", "Inner glow width", 4, 40, " dp"),
    OPACITY("opacity", "Glass opacity", 100);

    val minimum: Int
        get() = if (this == ZOOM) 25 else 0
}

/** An immutable snapshot can be shared by all current surfaces, including wallpaper fades. */
internal class GlassTuning(read: (GlassControl) -> Int = { it.initial }) {
    private val values =
        IntArray(GlassControl.entries.size) { i ->
            val control = GlassControl.entries[i]
            read(control).coerceIn(control.minimum, control.maximum)
        }

    operator fun get(control: GlassControl) = values[control.ordinal]

    fun fraction(control: GlassControl) = get(control) / 100f
}

/** One appearance value for both the wallpaper shader and translucent fallback. */
internal object GlassAppearance {
    const val KEY = "glassTintLevel"
    const val DEFAULT_LEVEL = 20

    fun saved(values: Map<String, *>): Int = (
        (values[KEY] ?: values[GlassControl.TINT.key] ?: values[GlassControl.FROST.key]) as? Int
            ?: DEFAULT_LEVEL
        ).coerceIn(0, 100)

    fun tuning(level: Int, dark: Boolean): GlassTuning {
        val fraction = level.coerceIn(0, 100) / 100f
        fun blend(clear: Int, tinted: Int) = (clear + (tinted - clear) * fraction).roundToInt()
        return GlassTuning { control ->
            when (control) {
                GlassControl.FROST -> level.coerceIn(0, 100)
                GlassControl.SHINE -> blend(98, 54)
                GlassControl.RIM -> 2
                GlassControl.TINT -> if (dark) blend(12, 32) else blend(12, 26)
                GlassControl.RED -> if (dark) blend(26, 20) else 98
                GlassControl.GREEN -> if (dark) blend(28, 22) else 99
                GlassControl.BLUE -> if (dark) blend(32, 26) else 100
                else -> control.initial
            }
        }
    }
}

/** Glisse's media lens, using the launcher's sharp and frosted wallpaper images. */
internal class SampledLens {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shader: RuntimeShader? = null
    private var source: LensImage? = null

    fun draw(
        canvas: Canvas,
        image: LensImage?,
        bounds: RectF,
        corner: Float,
        density: Float,
        x: Float,
        y: Float,
        screenW: Int,
        screenH: Int,
        alpha: Int,
        tuning: GlassTuning
    ): Boolean {
        if (
            Build.VERSION.SDK_INT < 33 ||
            !canvas.isHardwareAccelerated ||
            image == null ||
            image.sharp.isRecycled ||
            image.soft.isRecycled ||
            image.frosted.isRecycled
        ) {
            return false
        }

        val lens =
            shader
                ?: RuntimeShader(PROGRAM).also {
                    shader = it
                    paint.shader = it
                }
        if (source !== image) {
            lens.setInputShader("scene", filtered(image.sharp))
            lens.setInputShader("softScene", filtered(image.soft))
            lens.setInputShader("frostedScene", filtered(image.frosted))
            source = image
        }

        val width = screenW.coerceAtLeast(1).toFloat()
        val height = screenH.coerceAtLeast(1).toFloat()
        val radius = minOf(corner, bounds.width() / 2, bounds.height() / 2)
        lens.setFloatUniform("imageScale", image.sharp.width / width, image.sharp.height / height)
        lens.setFloatUniform("softScale", image.soft.width / width, image.soft.height / height)
        lens.setFloatUniform(
            "frostScale",
            image.frosted.width / width,
            image.frosted.height / height
        )
        lens.setFloatUniform("origin", x, y)
        lens.setFloatUniform("box", bounds.left, bounds.top, bounds.right, bounds.bottom)
        lens.setFloatUniform("radius", radius)
        val unit = minOf(minOf(width, height) / 1179f, density / 2.5f)
        lens.setFloatUniform("unit", unit)
        lens.setFloatUniform("level", tuning.fraction(GlassControl.FROST))
        lens.setFloatUniform("darkMode", if (tuning[GlassControl.RED] < 50) 1f else 0f)
        paint.alpha = alpha
        canvas.drawRect(bounds.left - 1, bounds.top - 1, bounds.right + 1, bounds.bottom + 1, paint)
        return true
    }

    private fun filtered(bitmap: Bitmap) =
        BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        }

    private companion object {
        // Android adaptation of src/internal/optics.ts at 0kzh/glisse@91ea5e9.
        // The MIT notice is packaged in res/raw/glisse_license.txt.
        const val PROGRAM =
            """
            uniform shader scene;
            uniform shader softScene;
            uniform shader frostedScene;
            uniform float2 origin;
            uniform float2 imageScale;
            uniform float2 softScale;
            uniform float2 frostScale;
            uniform float4 box;
            uniform float radius;
            uniform float unit;
            uniform float level;
            uniform float darkMode;

            half3 wallpaper(float2 point) {
                if (level < 0.005) return scene.eval(point * imageScale).rgb;
                if (level > 0.995) return frostedScene.eval(point * frostScale).rgb;
                half3 soft = softScene.eval(point * softScale).rgb;
                if (level <= 0.5) {
                    return mix(scene.eval(point * imageScale).rgb, soft, half(level * 2.0));
                }
                float t = (level - 0.5) * 2.0;
                return mix(soft, frostedScene.eval(point * frostScale).rgb, half(t * t));
            }

            half4 main(float2 point) {
                float2 halfSize = (box.zw - box.xy) * 0.5;
                float2 local = point - (box.xy + halfSize);
                float2 q = abs(local) - halfSize + radius;
                float2 v = max(q, 0.0);
                // The gradient of the continuous corner supplies both its normal and
                // the local scale that converts the implicit contour to pixel distance.
                float arc = pow(pow(v.x, 2.52) + pow(v.y, 2.52), 1.0 / 2.52);
                float2 grad = arc > 0.001 ? pow(v / arc, float2(1.52))
                    : (q.x > q.y ? float2(1, 0) : float2(0, 1));
                float lengthGrad = max(length(grad), 0.001);
                float d = (radius - arc - min(max(q.x, q.y), 0.0)) / lengthGrad;
                float coverage = clamp(d + 0.5, 0.0, 1.0);
                if (coverage <= 0.0) return half4(0.0);
                float2 normal = sign(local) * grad / lengthGrad;

                float deep = smoothstep(0.5, 1.0, level);
                float halfLevel = min(2.0 * level, 1.0);
                float depth = max(0.01, min(mix(59.0, 57.5, halfLevel) * unit,
                                            min(halfSize.x, halfSize.y) * 0.45));
                float t = clamp(d / depth, 0.0, 1.0);
                float bend = 3.07 * depth * pow(1.0 - pow(t, mix(0.55, 0.58, halfLevel)),
                                               mix(1.70, 1.73, halfLevel));
                // The refracted stripe turns through a rounder arc than the silhouette.
                float2 turn = max(q + min(2.0 * unit, 0.02 * radius), 0.0);
                float2 lensNormal = max(turn.x, turn.y) > 0.001
                    ? sign(local) * normalize(pow(turn, float2(0.84))) : normal;
                float frostedBend = min(7.0 * unit, depth * 0.12)
                    * exp(-max(d, 0.0) / (28.0 * unit));
                float2 samplePoint = point + origin - lensNormal * mix(bend, frostedBend, deep)
                    - local * mix(0.004, 0.002, halfLevel) * (1.0 - deep)
                    - float2(0.0, 0.7 * unit * (1.0 - halfLevel));
                float3 color = float3(wallpaper(samplePoint));

                float luma = dot(color, float3(0.2126, 0.7152, 0.0722));
                color = max(mix(float3(luma), color, mix(1.158, 1.146, darkMode)), 0.0);
                color = mix(0.905, 0.830, darkMode)
                    * pow(color, float3(mix(1.002, 1.016, darkMode)))
                    + mix(0.126, 0.071, darkMode);

                // A narrow rim and a broader reflection respond to the underlying
                // color. On a bright field the same reflection can lower a channel.
                float edgePixels = max(0.0, d) / unit;
                float2 fromEnd = float2(halfSize.x - abs(local.x), local.y);
                float reach = min(length(fromEnd) / (1.56 * min(halfSize.x, halfSize.y)), 1.0);
                float facing = pow(reach, 1.56);
                float line = clamp((3.72 + 1.48 * (1.0 - facing) - edgePixels) / 3.08, 0.0, 1.0);
                float rim = 0.98 * (pow(reach, 1.13) * line
                    + pow(reach, 2.60) * 0.47 * exp(-edgePixels / 5.93));
                color = clamp(color, 0.0, 1.0);
                luma = dot(color, float3(0.2126, 0.7152, 0.0722));
                float3 reflection = mix(0.262, 0.327, darkMode)
                    + mix(0.895, 0.456, darkMode) * color
                    - mix(0.704, 0.766, darkMode) * luma
                    - mix(0.971, 0.352, darkMode) * color * color
                    + mix(0.664, 0.361, darkMode) * color * luma;
                color += reflection * rim;
                float grazing = (1.0 - facing) * clamp((2.02 - edgePixels) / 1.51, 0.0, 1.0);
                if (grazing > 0.0) {
                    float3 behind = float3(scene.eval((point + origin) * imageScale).rgb);
                    color = mix(color, max(behind * 0.677 - 0.089, 0.0), grazing);
                }
                return half4(half3(clamp(color, 0.0, 1.0) * coverage), half(coverage));
            }
        """
    }
}
