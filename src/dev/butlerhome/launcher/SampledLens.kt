package dev.butlerhome.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build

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
    lens.setFloatUniform("frostScale", image.frosted.width / width, image.frosted.height / height)
    lens.setFloatUniform("origin", x, y)
    lens.setFloatUniform("box", bounds.left, bounds.top, bounds.right, bounds.bottom)
    lens.setFloatUniform("radius", radius)
    lens.setFloatUniform("density", density)
    lens.setFloatUniform("curvature", curvature / 100f)
    lens.setFloatUniform("frost", frost / 100f)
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
            uniform float frost;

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
                float depth = min(40.0 * density, min(halfSize.x, halfSize.y));
                float2 turn = abs(local) - halfSize + min(max(radius, depth), min(halfSize.x, halfSize.y));
                float2 outward = min(turn.x, turn.y) > 0.0 ? sign(local) * normalize(turn)
                    : turn.x > turn.y ? float2(sign(local.x), 0.0) : float2(0.0, sign(local.y));

                float x = clamp(-edge / max(depth, 0.001), 0.0, 1.0);
                // The ideal bevel has an infinite slope at the rim. Extend its tangent
                // over the outer tenth so all seven rays still move forward at full bend.
                float t = max(x, 0.1);
                float arc = sqrt((2.0 - t) * t);
                float bevel = 1.0 - arc + (t - x) * (1.0 - t) / arc;
                float pull = curvature * depth * 0.32 * bevel;
                float2 base = point + origin - outward * pull;
                float2 spread = outward * pull * 0.2;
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

                color = mix(color, half3(0.91, 0.94, 0.97), half(0.035 + frost * 0.19));
                float line = clamp(1.0 + edge / density, 0.0, 1.0);
                float glow = clamp(1.0 + edge / (4.0 * density), 0.0, 1.0);
                float facing = dot(outward, float2(-0.7071, -0.7071));
                float shine = 0.2 * (0.3 + 0.7 * max(facing, -0.6 * facing))
                              * max(line * line, 0.45 * glow * glow);
                return half4(mix(color, half3(1.0), half(shine)), 1.0);
            }
        """
  }
}
