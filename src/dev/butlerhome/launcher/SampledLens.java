package dev.butlerhome.launcher;
import android.graphics.*;
import android.os.Build;
/** A screen-space lens over an explicitly supplied image, never a screenshot or default wallpaper.
 * AGSL samples displaced RGB coordinates. This cannot sample other windows or a live wallpaper.
 */
final class SampledLens {
    private RuntimeShader shader;private LensImage source;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    // Smoothstep has peak slope 1.5. Limiting displacement to .365 of the band
    // keeps the sampled coordinates moving forward even at maximum curvature.
    private static final String PROGRAM=
        "uniform shader scene;uniform shader frostedScene;uniform float2 origin;uniform float2 imageScale;uniform float2 frostScale;uniform float4 box;uniform float radius;uniform float frost;uniform float density;uniform float opacity;uniform float curvature;"+
        "half4 sampleScene(float2 p){return scene.eval(p*imageScale);}"+
        "half4 main(float2 p){float2 center=(box.xy+box.zw)*.5;float2 halfSize=(box.zw-box.xy)*.5;float2 local=p-center;float2 q=abs(local)-(halfSize-radius);"+
        "float distance=length(max(q,0.0))+min(max(q.x,q.y),0.0)-radius;float2 normal=normalize(max(q,0.0)+float2(.001))*sign(local);"+
        "if(q.x<0.0)normal=float2(0.0,sign(local.y));if(q.y<0.0)normal=float2(sign(local.x),0.0);"+
        "float band=min(40.0*density,min(halfSize.x,halfSize.y));float edge=1.0-smoothstep(0.0,band,max(0.0,-distance));float2 bend=-curvature*edge*normal*band*.32;float2 world=p+origin;"+
        "float2 split=normal*curvature*edge*band*.045;half4 clear=half4(sampleScene(world+bend+split).r,sampleScene(world+bend).g,sampleScene(world+bend-split).b,1.0);"+
        "half4 blurred=half4(frostedScene.eval((world+bend+split)*frostScale).r,frostedScene.eval((world+bend)*frostScale).g,frostedScene.eval((world+bend-split)*frostScale).b,1.0);"+
        "half4 color=mix(clear,blurred,half(frost));color.rgb=mix(color.rgb,half3(.91,.94,.97),half(.035+frost*.19));"+
        "float spec=pow(edge,3.0)*(.025+.035*max(0.0,-normal.y));color.rgb+=half3(spec);return half4(color.rgb*half(opacity),half(opacity));}";
    private BitmapShader filtered(Bitmap bitmap){BitmapShader input=new BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);input.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);return input;}
    boolean draw(Canvas canvas,LensImage image,RectF bounds,float corner,float frost,int curvature,float density,float x,float y,int screenW,int screenH,int alpha){
        if(Build.VERSION.SDK_INT<33||!canvas.isHardwareAccelerated()||image==null||image.sharp.isRecycled())return false;
        if(shader==null)shader=new RuntimeShader(PROGRAM);
        if(source!=image){source=image;shader.setInputShader("scene",filtered(image.sharp));shader.setInputShader("frostedScene",filtered(image.frosted));}
        shader.setFloatUniform("curvature",curvature/100f);shader.setFloatUniform("origin",x,y);shader.setFloatUniform("imageScale",image.sharp.getWidth()/(float)Math.max(1,screenW),image.sharp.getHeight()/(float)Math.max(1,screenH));shader.setFloatUniform("frostScale",image.frosted.getWidth()/(float)Math.max(1,screenW),image.frosted.getHeight()/(float)Math.max(1,screenH));shader.setFloatUniform("box",bounds.left,bounds.top,bounds.right,bounds.bottom);corner=Math.min(corner,Math.min(bounds.width(),bounds.height())*.5f);shader.setFloatUniform("radius",corner);shader.setFloatUniform("opacity",alpha/255f);shader.setFloatUniform("frost",frost/100f);shader.setFloatUniform("density",density);paint.setShader(shader);canvas.drawRoundRect(bounds,corner,corner,paint);return true;
    }
}
