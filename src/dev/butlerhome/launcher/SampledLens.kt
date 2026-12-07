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
    DOCK_OPACITY("dockGlassOpacity", "Home and control glass opacity", 100),
    DRAWER_OPACITY("drawerGlassOpacity", "Drawer and panel glass opacity", 63);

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

    fun tuning(level: Int): GlassTuning {
        val fraction = level.coerceIn(0, 100) / 100f
        fun blend(clear: Int, tinted: Int) = (clear + (tinted - clear) * fraction).roundToInt()
        return GlassTuning { control ->
            when (control) {
                GlassControl.FROST -> blend(20, 82)
                GlassControl.CURVATURE -> blend(91, 60)
                GlassControl.DEPTH -> blend(25, 18)
                GlassControl.ZOOM -> blend(105, 102)
                GlassControl.SHINE -> blend(92, 77)
                GlassControl.AMBIENT -> 19
                GlassControl.FILL -> 74
                GlassControl.RIM -> 2
                GlassControl.GLOW -> 43
                GlassControl.GLOW_WIDTH -> 5
                GlassControl.TINT -> blend(20, 76)
                GlassControl.RED -> 12
                GlassControl.GREEN -> 13
                GlassControl.BLUE -> 16
                GlassControl.BRIGHTNESS -> blend(100, 82)
                GlassControl.SATURATION -> blend(105, 90)
                GlassControl.DOCK_OPACITY -> blend(95, 100)
                GlassControl.DRAWER_OPACITY -> blend(79, 94)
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
        frost: Float,
        curvature: Int,
        density: Float,
        x: Float,
        y: Float,
        screenW: Int,
        screenH: Int,
        alpha: Int,
        tuning: GlassTuning,
        dock: Boolean
    ): Boolean {
        if (
            Build.VERSION.SDK_INT < 33 ||
            !canvas.isHardwareAccelerated ||
            image == null ||
            image.sharp.isRecycled ||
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
            lens.setInputShader("frostedScene", filtered(image.frosted))
            source = image
        }

        val width = screenW.coerceAtLeast(1).toFloat()
        val height = screenH.coerceAtLeast(1).toFloat()
        val radius = minOf(corner, bounds.width() / 2, bounds.height() / 2)
        lens.setFloatUniform("imageScale", image.sharp.width / width, image.sharp.height / height)
        lens.setFloatUniform(
            "frostScale",
            image.frosted.width / width,
            image.frosted.height / height
        )
        lens.setFloatUniform("origin", x, y)
        lens.setFloatUniform("box", bounds.left, bounds.top, bounds.right, bounds.bottom)
        lens.setFloatUniform("radius", radius)
        lens.setFloatUniform("density", density)
        lens.setFloatUniform("curvature", curvature / 100f * if (dock) .27f else 1f)
        lens.setFloatUniform("dock", if (dock) 1f else 0f)
        lens.setFloatUniform("frost", frost / 100f)
        lens.setFloatUniform(
            "optics",
            tuning[GlassControl.DEPTH].toFloat(),
            tuning.fraction(GlassControl.DISPERSION),
            1f + (tuning.fraction(GlassControl.ZOOM) - 1f) * if (dock) .12f else 1f,
            tuning.fraction(GlassControl.BRIGHTNESS)
        )
        lens.setFloatUniform("saturation", tuning.fraction(GlassControl.SATURATION))
        lens.setFloatUniform(
            "tint",
            tuning.fraction(GlassControl.RED),
            tuning.fraction(GlassControl.GREEN),
            tuning.fraction(GlassControl.BLUE),
            tuning.fraction(GlassControl.TINT)
        )
        val angle = Math.toRadians(tuning[GlassControl.ANGLE].toDouble())
        lens.setFloatUniform(
            "lightDirection",
            kotlin.math.cos(angle).toFloat(),
            kotlin.math.sin(angle).toFloat()
        )
        lens.setFloatUniform(
            "light",
            tuning.fraction(GlassControl.SHINE),
            tuning.fraction(GlassControl.AMBIENT),
            tuning.fraction(GlassControl.FILL),
            tuning.fraction(GlassControl.GLOW)
        )
        lens.setFloatUniform(
            "widths",
            tuning[GlassControl.RIM] * density,
            tuning[GlassControl.GLOW_WIDTH] * density
        )
        paint.alpha = alpha
        canvas.drawRoundRect(bounds, radius, radius, paint)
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
            uniform shader frostedScene;
            uniform float2 origin;
            uniform float2 imageScale;
            uniform float2 frostScale;
            uniform float4 box;
            uniform float radius;
            uniform float density;
            uniform float curvature;
            uniform float dock;
            uniform float frost;
            uniform float4 optics;
            uniform float saturation;
            uniform float4 tint;
            uniform float2 lightDirection;
            uniform float4 light;
            uniform float2 widths;

            half3 wallpaper(float2 point) {
                if (frost <= 0.0) return scene.eval(point * imageScale).rgb;
                if (frost >= 1.0) return frostedScene.eval(point * frostScale).rgb;
                return mix(scene.eval(point * imageScale).rgb,
                           frostedScene.eval(point * frostScale).rgb, half(frost));
            }

            half4 main(float2 point) {
                float2 halfSize = (box.zw - box.xy) * 0.5;
                float2 local = point - (box.xy + halfSize);
                float2 corner = abs(local) - halfSize + radius;
                float edge = length(max(corner, 0.0)) + min(max(corner.x, corner.y), 0.0) - radius;
                float depth = min(optics.x * density, min(halfSize.x, halfSize.y));
                float2 turn = abs(local) - halfSize
                    + min(max(radius, depth), min(halfSize.x, halfSize.y));
                float2 outward = min(turn.x, turn.y) > 0.0 ? sign(local) * normalize(turn)
                    : turn.x > turn.y ? float2(sign(local.x), 0.0) : float2(0.0, sign(local.y));

                float x = clamp(-edge / max(depth, 0.001), 0.0, 1.0);
                // The ideal bevel has an infinite slope at the rim. Extend its tangent
                // over the outer tenth so all seven rays still move forward at full bend.
                float slope = curvature * 0.78 * (1.0 + optics.y) * optics.z;
                float tangent = max(0.1, 1.0 - inversesqrt(1.0 + 1.01 * slope * slope));
                float t = max(x, tangent);
                float arc = sqrt((2.0 - t) * t);
                float bevel = 1.0 - arc + (t - x) * (1.0 - t) / arc;
                float pull = curvature * depth * 0.78 * bevel;
                float2 base = point + origin + local * (1.0 / optics.z - 1.0) - outward * pull;
                float2 spread = outward * pull * optics.y;
                half3 color = wallpaper(base);
                if (dot(spread, spread) >= 0.04) {
                    half3 a = wallpaper(base + spread);
                    half3 b = wallpaper(base + spread * (2.0 / 3.0));
                    half3 c = wallpaper(base + spread / 3.0);
                    half3 e = wallpaper(base - spread / 3.0);
                    half3 f = wallpaper(base - spread * (2.0 / 3.0));
                    half3 g = wallpaper(base - spread);
                    color = half3((3.0*a.r + 2.0*b.r + c.r) / 6.0,
                                  (b.g + 2.0*c.g + 3.0*color.g + 2.0*e.g + f.g) / 9.0,
                                  (e.b + 2.0*f.b + 3.0*g.b) / 6.0);
                }

                color = min(color * half(optics.w), half3(1.0));
                half grey = dot(color, half3(0.2126, 0.7152, 0.0722));
                color = clamp(mix(half3(grey), color, half(saturation)), 0.0, 1.0);
                float baseTint = 0.035 + frost * 0.19;
                float tintAlpha = tint.w <= 0.5 ? baseTint * (2.0 * tint.w)
                    : mix(baseTint, 1.0, 2.0 * tint.w - 1.0);
                color = mix(color, half3(tint.rgb), half(tintAlpha));
                float line = widths.x > 0.0
                    ? clamp(1.0 + edge / max(widths.x, 0.001), 0.0, 1.0) : 0.0;
                float glow = widths.y > 0.0
                    ? clamp(1.0 + edge / max(widths.y, 0.001), 0.0, 1.0) : 0.0;
                float facing = dot(outward, lightDirection);
                float vertical = outward.y * outward.y;
                float shine = light.x * vertical * vertical
                              * mix(light.y, 1.0, max(facing, -light.z * facing))
                              * max(line * line, light.w * glow * glow);
                if (dock > 0.5) {
                    float along = local.x / max(halfSize.x, 1.0);
                    float catchLight = 1.0 - smoothstep(0.0, 1.05, abs(along - outward.y * 0.56));
                    shine *= 0.035 + 0.19 * catchLight;
                }
                return half4(mix(color, half3(1.0), half(shine)), 1.0);
            }
        """
    }
}
