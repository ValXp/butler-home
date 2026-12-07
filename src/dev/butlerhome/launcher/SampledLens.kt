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
                GlassControl.FROST -> blend(32, 82)
                GlassControl.CURVATURE -> blend(98, 56)
                GlassControl.DEPTH -> blend(28, 18)
                GlassControl.DISPERSION -> blend(22, 8)
                GlassControl.ZOOM -> blend(110, 103)
                GlassControl.SHINE -> blend(84, 64)
                GlassControl.AMBIENT -> if (dark) 24 else 36
                GlassControl.FILL -> 78
                GlassControl.RIM -> 2
                GlassControl.GLOW -> 54
                GlassControl.GLOW_WIDTH -> 9
                GlassControl.TINT -> if (dark) blend(12, 62) else blend(16, 68)
                GlassControl.RED -> if (dark) 10 else 94
                GlassControl.GREEN -> if (dark) 12 else 96
                GlassControl.BLUE -> if (dark) 16 else 100
                GlassControl.BRIGHTNESS -> if (dark) blend(94, 62) else blend(108, 106)
                GlassControl.SATURATION -> blend(116, 108)
                GlassControl.OPACITY -> blend(98, 100)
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
        lens.setFloatUniform("density", density)
        lens.setFloatUniform("curvature", tuning.fraction(GlassControl.CURVATURE) * .68f)
        lens.setFloatUniform("frost", tuning.fraction(GlassControl.FROST))
        lens.setFloatUniform(
            "optics",
            tuning[GlassControl.DEPTH].toFloat(),
            tuning.fraction(GlassControl.DISPERSION),
            1f + (tuning.fraction(GlassControl.ZOOM) - 1f) * .12f,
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
            uniform shader softScene;
            uniform shader frostedScene;
            uniform float2 origin;
            uniform float2 imageScale;
            uniform float2 softScale;
            uniform float2 frostScale;
            uniform float4 box;
            uniform float radius;
            uniform float density;
            uniform float curvature;
            uniform float frost;
            uniform float4 optics;
            uniform float saturation;
            uniform float4 tint;
            uniform float2 lightDirection;
            uniform float4 light;
            uniform float2 widths;

            half3 wallpaper(float2 point, float amount) {
                if (amount <= 0.0) return scene.eval(point * imageScale).rgb;
                if (amount >= 1.0) return frostedScene.eval(point * frostScale).rgb;
                if (amount <= 0.35) {
                    return mix(scene.eval(point * imageScale).rgb,
                               softScene.eval(point * softScale).rgb,
                               half(amount / 0.35));
                }
                return mix(softScene.eval(point * softScale).rgb,
                           frostedScene.eval(point * frostScale).rgb,
                           half((amount - 0.35) / 0.65));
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
                float slope = curvature * 1.25 * (1.0 + optics.y) * optics.z;
                float tangent = max(0.1, 1.0 - inversesqrt(1.0 + 1.01 * slope * slope));
                float t = max(x, tangent);
                float arc = sqrt((2.0 - t) * t);
                float bevel = 1.0 - arc + (t - x) * (1.0 - t) / arc;
                // Blend edge normal with subtle radial lens pull so even vertical ridges
                // bend cleanly into iOS Liquid Glass's curved edge refraction.
                float2 radial = local / max(length(local), 1.0);
                float2 lensDir = normalize(outward + radial * 0.42);
                float pull = curvature * depth * 1.25 * bevel;
                float2 base = point + origin + local * (1.0 / optics.z - 1.0) - lensDir * pull;
                float2 spread = lensDir * pull * optics.y;
                float localFrost = mix(frost * 0.42, frost, x);
                half3 color = wallpaper(base, localFrost);
                if (dot(spread, spread) >= 0.04) {
                    half3 a = wallpaper(base + spread, localFrost);
                    half3 b = wallpaper(base + spread * (2.0 / 3.0), localFrost);
                    half3 c = wallpaper(base + spread / 3.0, localFrost);
                    half3 e = wallpaper(base - spread / 3.0, localFrost);
                    half3 f = wallpaper(base - spread * (2.0 / 3.0), localFrost);
                    half3 g = wallpaper(base - spread, localFrost);
                    color = half3((3.0*a.r + 2.0*b.r + c.r) / 6.0,
                                  (b.g + 2.0*c.g + 3.0*color.g + 2.0*e.g + f.g) / 9.0,
                                  (e.b + 2.0*f.b + 3.0*g.b) / 6.0);
                }

                float bgLuma = dot(float3(color), float3(0.2126, 0.7152, 0.0722));
                color = clamp(color * half(optics.w), 0.0, 1.0);
                half grey = dot(color, half3(0.2126, 0.7152, 0.0722));
                color = clamp(mix(half3(grey), color, half(saturation)), 0.0, 1.0);

                float tintLuma = dot(tint.rgb, float3(0.2126, 0.7152, 0.0722));
                float isDark = tintLuma < 0.5 ? 1.0 : 0.0;
                float tintAlpha = clamp(tint.w, 0.0, 0.84);
                color = mix(color, half3(tint.rgb), half(tintAlpha));

                // Gentle top-to-bottom internal glass illumination matching iOS 27 dock gradient.
                float yNorm = local.y / max(halfSize.y, 1.0);
                float sheenScale = isDark > 0.5
                    ? mix(0.03, 0.05, tintAlpha)
                    : mix(0.065, 0.10, tintAlpha);
                float bodySheen = smoothstep(0.90, -0.95, yNorm) * sheenScale;
                color = mix(color, half3(0.96, 0.98, 1.0), half(bodySheen));

                // Soft 3D glass bevel glow + crisp outer glass catchlight matching iOS 27.
                // Scales with local backdrop brightness so dark areas stay refined while bright
                // areas gleam cleanly with real physical glass thickness.
                float crispW = max(widths.x * 0.55, 1.0 * density);
                float crispRim = smoothstep(-crispW, -0.05 * density, edge);
                float rimW = max(widths.x * 1.25, 2.5 * density);
                float rimMask = pow(clamp(1.0 + edge / max(rimW, 0.001), 0.0, 1.0), 1.7);
                float glowMask = widths.y > 0.0
                    ? pow(clamp(1.0 + edge / max(widths.y, 0.001), 0.0, 1.0), 2.0) : 0.0;
                float facing = dot(outward, lightDirection);
                float primary = pow(max(facing, 0.0), 1.35);
                float secondary = pow(max(-facing, 0.0), 1.55) * light.z;
                float verticalBias = 0.56 + 0.44 * abs(outward.y);
                float lumaMod = mix(0.62, 1.24, bgLuma);
                float rimEnergy = clamp(light.y + primary * 0.68 + secondary * 0.52, 0.0, 1.0)
                    * verticalBias * lumaMod;
                float glowEnergy = (primary * 0.55 + secondary * 0.42 + light.y * 0.35)
                    * light.w * lumaMod;
                float crispStrength = isDark > 0.5 ? 0.24 : mix(0.32, 0.38, tintAlpha);
                float rimStrength = isDark > 0.5 ? 0.36 : mix(0.44, 0.54, tintAlpha);
                float glowStrength = isDark > 0.5 ? 0.20 : mix(0.26, 0.32, tintAlpha);
                float spec = light.x * (crispRim * rimEnergy * crispStrength
                                        + rimMask * rimEnergy * rimStrength
                                        + glowMask * glowEnergy * glowStrength);
                color = mix(color, half3(0.94, 0.96, 1.0), half(clamp(spec, 0.0, 0.62)));

                // Subtle outer edge definition in Light Mode against very bright wallpapers.
                if (isDark < 0.5) {
                    float outerStroke = smoothstep(-0.85 * density, 0.0, edge);
                    float brightEdge = smoothstep(0.62, 0.95, bgLuma) * 0.10 * outerStroke;
                    color = mix(color, half3(0.08, 0.10, 0.14), half(brightEdge));
                }
                return half4(color, 1.0);
            }
        """
    }
}
