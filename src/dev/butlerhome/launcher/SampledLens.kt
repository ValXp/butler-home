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
                GlassControl.FROST -> blend(22, 82)
                GlassControl.CURVATURE -> blend(98, 52)
                GlassControl.DEPTH -> blend(22, 14)
                GlassControl.DISPERSION -> blend(6, 2)
                GlassControl.ZOOM -> blend(108, 102)
                GlassControl.SHINE -> blend(84, 58)
                GlassControl.AMBIENT -> if (dark) 42 else 48
                GlassControl.FILL -> 82
                GlassControl.RIM -> 1
                GlassControl.GLOW -> 30
                GlassControl.GLOW_WIDTH -> 4
                GlassControl.TINT -> if (dark) blend(12, 32) else blend(12, 26)
                GlassControl.RED -> if (dark) blend(26, 20) else 98
                GlassControl.GREEN -> if (dark) blend(28, 22) else 99
                GlassControl.BLUE -> if (dark) blend(32, 26) else 100
                GlassControl.BRIGHTNESS -> if (dark) blend(100, 96) else blend(112, 108)
                GlassControl.SATURATION -> if (dark) blend(116, 110) else blend(118, 112)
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
        canvas.drawRect(bounds, paint)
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
                if (amount >= 0.82) return frostedScene.eval(point * frostScale).rgb;
                if (amount <= 0.25) {
                    return mix(scene.eval(point * imageScale).rgb,
                               softScene.eval(point * softScale).rgb,
                               half(amount / 0.25));
                }
                return mix(softScene.eval(point * softScale).rgb,
                           frostedScene.eval(point * frostScale).rgb,
                           half((amount - 0.25) / 0.57));
            }

            half4 main(float2 point) {
                float2 halfSize = (box.zw - box.xy) * 0.5;
                float2 local = point - (box.xy + halfSize);
                float minHalf = min(halfSize.x, halfSize.y);
                // Continuous iOS superellipse (squircle, n=2.5) matching iPhone 15 Pro corners.
                float sqR = min(radius * 1.235, minHalf);
                float sqExp = mix(2.5, 2.0, smoothstep(0.92, 1.0, sqR / max(minHalf, 1.0)));
                float2 q = abs(local) - (halfSize - sqR);
                float2 posQ = max(q, 0.0);
                float cornerDist = (posQ.x > 0.0 || posQ.y > 0.0)
                    ? pow(pow(max(posQ.x, 1e-4), sqExp) + pow(max(posQ.y, 1e-4), sqExp),
                          1.0 / sqExp)
                    : 0.0;
                float edge = cornerDist + min(max(q.x, q.y), 0.0) - sqR;
                float shapeAlpha = smoothstep(0.65, -0.65, edge);
                if (shapeAlpha <= 0.0) return half4(0.0);

                float depth = min(optics.x * density, minHalf);
                float2 turn = abs(local) - halfSize + min(max(sqR, depth), minHalf);
                float2 outward = min(turn.x, turn.y) > 0.0 ? sign(local) * normalize(turn)
                    : turn.x > turn.y ? float2(sign(local.x), 0.0) : float2(0.0, sign(local.y));

                float x = clamp(-edge / max(depth, 0.001), 0.0, 1.0);
                // Tight glossy edge-refraction pinch along the outer bezel lip.
                float bevel = pow(1.0 - x, 2.8);
                float2 radial = local / max(length(local), 1.0);
                float2 lensDir = normalize(outward + radial * 0.35);
                float pull = curvature * depth * 2.4 * bevel;
                float2 base = point + origin + local * (1.0 / optics.z - 1.0) - lensDir * pull;
                float2 spread = lensDir * pull * optics.y;
                float localFrost = mix(frost * 0.20, frost, smoothstep(0.0, 0.65, x));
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
                if (isDark > 0.5) {
                    // Multiplicative smoked darkening + subtle floor preserves full chroma
                    // on colorful wallpapers while hitting iPhone 15 Pro dark luminance targets.
                    float darkGain = mix(0.84, 0.74, clamp((tintAlpha - 0.12) / 0.20, 0.0, 1.0));
                    float darkFloor = mix(0.068, 0.088, clamp((tintAlpha - 0.12) / 0.20, 0.0, 1.0));
                    color = clamp(color * half(darkGain) + half3(darkFloor), 0.0, 1.0);
                    color = mix(color, half3(tint.rgb), half(tintAlpha * 0.15));
                } else {
                    // Vibrant translucent glass lift in Light Mode without milky washout.
                    float lightMix = clamp((tintAlpha - 0.12) / 0.14, 0.0, 1.0);
                    float lightFloor = mix(0.115, 0.145, lightMix);
                    color = clamp(color * half(0.88) + half3(lightFloor), 0.0, 1.0);
                    color = mix(color, half3(tint.rgb), half(tintAlpha * 0.25));
                }

                // Whisper-light top-to-bottom internal glass sheen matching iPhone 15 Pro.
                float yNorm = local.y / max(halfSize.y, 1.0);
                float sheenScale = isDark > 0.5 ? 0.015 : 0.025;
                float bodySheen = smoothstep(0.85, -0.95, yNorm) * sheenScale;
                color = mix(color, half3(1.0), half(bodySheen));

                // Crisp continuous 1.25dp 360-degree specular rim visible even on dark sides
                // and corners, matching the 12 iPhone 15 Pro reference screenshots.
                float rimW = max(widths.x * 1.25, 1.25 * density);
                float rimMask = smoothstep(-rimW, -0.1 * density, edge);
                float glowMask = widths.y > 0.0
                    ? pow(clamp(1.0 + edge / max(widths.y, 0.001), 0.0, 1.0), 2.2) : 0.0;
                float facing = dot(outward, lightDirection);
                float primary = pow(max(facing, 0.0), 1.3);
                float secondary = pow(max(-facing, 0.0), 1.5) * light.z;
                float lumaMod = mix(0.75, 1.18, smoothstep(0.05, 0.75, bgLuma));
                float rimEnergy = clamp(light.y + primary * 0.70 + secondary * 0.52, 0.0, 1.0)
                    * lumaMod;
                float glowEnergy = (primary * 0.55 + secondary * 0.42 + light.y * 0.25)
                    * light.w * lumaMod;
                float rimStrength = isDark > 0.5 ? 0.36 : 0.48;
                float glowStrength = isDark > 0.5 ? 0.10 : 0.14;
                float spec = light.x * (rimMask * rimEnergy * rimStrength
                                        + glowMask * glowEnergy * glowStrength);
                color = mix(color, half3(0.97, 0.99, 1.0), half(clamp(spec, 0.0, 0.55)));

                // Subtle outer edge definition in Light Mode against very bright wallpapers.
                if (isDark < 0.5) {
                    float outerStroke = smoothstep(-0.85 * density, 0.0, edge);
                    float brightEdge = smoothstep(0.68, 0.96, bgLuma) * 0.10 * outerStroke;
                    color = mix(color, half3(0.08, 0.10, 0.14), half(brightEdge));
                }
                return half4(color * half(shapeAlpha), half(shapeAlpha));
            }
        """
    }
}
