package dev.butlerhome.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build

/** A screen-space lens that samples only the supplied image. */
internal class SampledLens {
    private var shader: RuntimeShader? = null
    private var source: LensImage? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun filtered(bitmap: Bitmap) =
        BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        }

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
                image.sharp.isRecycled
        ) {
            return false
        }
        val lens = shader ?: RuntimeShader(PROGRAM).also { shader = it }
        if (source !== image) {
            source = image
            lens.setInputShader("scene", filtered(image.sharp))
            lens.setInputShader("frostedScene", filtered(image.frosted))
        }
        val width = screenW.coerceAtLeast(1).toFloat()
        val height = screenH.coerceAtLeast(1).toFloat()
        val radius = minOf(corner, minOf(bounds.width(), bounds.height()) * 0.5f)
        lens.setFloatUniform("curvature", curvature / 100f)
        lens.setFloatUniform("origin", x, y)
        lens.setFloatUniform("imageScale", image.sharp.width / width, image.sharp.height / height)
        lens.setFloatUniform(
            "frostScale",
            image.frosted.width / width,
            image.frosted.height / height,
        )
        lens.setFloatUniform("box", bounds.left, bounds.top, bounds.right, bounds.bottom)
        lens.setFloatUniform("radius", radius)
        lens.setFloatUniform("opacity", alpha / 255f)
        lens.setFloatUniform("frost", frost / 100f)
        lens.setFloatUniform("density", density)
        paint.shader = lens
        canvas.drawRoundRect(bounds, radius, radius, paint)
        return true
    }

    private companion object {
        // Smoothstep peaks at slope 1.5. Keep displacement below .365 of the band so
        // the sampled coordinates move forward even at maximum curvature.
        const val PROGRAM =
            """
            uniform shader scene;
            uniform shader frostedScene;
            uniform float2 origin;
            uniform float2 imageScale;
            uniform float2 frostScale;
            uniform float4 box;
            uniform float radius;
            uniform float frost;
            uniform float density;
            uniform float opacity;
            uniform float curvature;

            half4 sampleScene(float2 p) {
                return scene.eval(p * imageScale);
            }

            half4 main(float2 p) {
                float2 center = (box.xy + box.zw) * .5;
                float2 halfSize = (box.zw - box.xy) * .5;
                float2 local = p - center;
                float2 q = abs(local) - (halfSize - radius);
                float distance = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;
                float2 normal = normalize(max(q, 0.0) + float2(.001)) * sign(local);
                if (q.x < 0.0) normal = float2(0.0, sign(local.y));
                if (q.y < 0.0) normal = float2(sign(local.x), 0.0);
                float band = min(40.0 * density, min(halfSize.x, halfSize.y));
                float edge = 1.0 - smoothstep(0.0, band, max(0.0, -distance));
                float2 bend = -curvature * edge * normal * band * .32;
                float2 world = p + origin;
                float2 split = normal * curvature * edge * band * .045;
                half4 clear = half4(sampleScene(world + bend + split).r,
                                    sampleScene(world + bend).g,
                                    sampleScene(world + bend - split).b, 1.0);
                half4 blurred = half4(frostedScene.eval((world + bend + split) * frostScale).r,
                                      frostedScene.eval((world + bend) * frostScale).g,
                                      frostedScene.eval((world + bend - split) * frostScale).b, 1.0);
                half4 color = mix(clear, blurred, half(frost));
                color.rgb = mix(color.rgb, half3(.91, .94, .97), half(.035 + frost * .19));
                float spec = pow(edge, 3.0) * (.025 + .035 * max(0.0, -normal.y));
                color.rgb += half3(spec);
                return half4(color.rgb * half(opacity), half(opacity));
            }
        """
    }
}
