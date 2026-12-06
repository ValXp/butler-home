package dev.butlerhome.launcher;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Sampled dock optics; other controls composite translucent material over actual content. */
final class LiquidGlass extends Drawable {
    static final int DEFAULT_CURVATURE=35;
    static final int DOCK=0, CONTROL=1, PANEL=2, DRAWER=3;
    private final float density, corner;
    private final int kind;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF lens=new RectF();
    private final Path clip=new Path();
    private Shader body, sheen, rim;
    private int alpha=255, frost=55,curvature=DEFAULT_CURVATURE;
    void curvature(int value){if(curvature!=value){curvature=value;invalidateSelf();}}
    private boolean blurred;private LensImage sampled;private int screenW,screenH;private final SampledLens renderer=new SampledLens();private final int[] origin=new int[2];
    private LensImage previous;
    private SampledLens oldRenderer;
    private float mix=1;
    void fadeFrom(LensImage old,float progress){
        if(kind!=DOCK&&kind!=DRAWER)return;
        previous=old;mix=progress;
        if(old==null)oldRenderer=null;
        invalidateSelf();
    }
    void backdrop(LensImage image,int width,int height){sampled=image;screenW=width;screenH=height;invalidateSelf();}
    LiquidGlass(Context context,int radius,int role){density=context.getResources().getDisplayMetrics().density;corner=radius*density;kind=role;}
    void material(int value,boolean hasBlur){
        value=Math.max(0,Math.min(100,value));
        if(frost==value&&blurred==hasBlur)return;
        frost=value;blurred=hasBlur;rebuild();invalidateSelf();
    }
    int frost(){return frost;}
    private int color(int a,int rgb){return (a<<24)|(rgb&0xffffff);}
    @Override protected void onBoundsChange(Rect bounds){rebuild();}
    private void rebuild(){
        Rect b=getBounds();if(b.isEmpty())return;
        lens.set(b.left,b.top,b.right,b.bottom);lens.inset(density*.75f,density*.75f);
        clip.reset();clip.addRoundRect(lens,corner,corner,Path.Direction.CW);
        float f=frost/100f;
        // Dock holds icons, so it can be clearer. Text surfaces retain a contrast floor.
        boolean optical=kind==DOCK||kind==DRAWER;
        int opacity=optical?Math.round(blurred?18+50*f:30+100*f):kind==CONTROL?Math.round((blurred?82:100)+45*f):Math.round((blurred?148:194)+45*f);
        int tint=optical?0xe8edf2:0x20232a;
        body=new LinearGradient(0,lens.top,0,lens.bottom,
            new int[]{color(Math.min(255,opacity+4),tint),color(opacity,tint),color(Math.min(255,opacity+8),tint)},
            new float[]{0,.55f,1},Shader.TileMode.CLAMP);
        sheen=new RadialGradient(lens.left+lens.width()*.12f,lens.top-lens.height()*.5f,
            Math.max(density,lens.width()*.8f),new int[]{color(12,0xffffff),0x00ffffff},null,Shader.TileMode.CLAMP);
        rim=new LinearGradient(lens.left,lens.top,lens.right,lens.bottom,
            new int[]{0x48ffffff,0x12ffffff,0x08000000,0x25ffffff},new float[]{0,.32f,.68f,1},Shader.TileMode.CLAMP);
    }
    @Override public void draw(Canvas c){
        if(body==null)return;
        android.graphics.drawable.Drawable.Callback target=getCallback();for(int n=0;n<8&&target instanceof Drawable;n++)target=((Drawable)target).getCallback();
        if((kind==DOCK||kind==DRAWER)&&sampled!=null&&target instanceof android.view.View){((android.view.View)target).getLocationOnScreen(origin);
            int opacity=kind==DRAWER?Math.round(alpha*.63f):alpha;
            if(previous!=null&&mix<1&&c.isHardwareAccelerated()&&android.os.Build.VERSION.SDK_INT>=33){
                if(oldRenderer==null)oldRenderer=new SampledLens();
                int layer=c.saveLayerAlpha(lens,opacity);
                drawImage(c,oldRenderer,previous,255);
                drawImage(c,renderer,sampled,Math.round(255*mix));
                c.restoreToCount(layer);
                return;
            }
            if(drawImage(c,renderer,sampled,opacity))return;
        }
        paint.setAlpha(alpha);paint.setStyle(Paint.Style.FILL);paint.setShader(body);c.drawRoundRect(lens,corner,corner,paint);
        c.save();c.clipPath(clip);paint.setShader(sheen);c.drawRect(lens,paint);c.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(density*.8f);paint.setShader(rim);c.drawRoundRect(lens,corner,corner,paint);paint.setShader(null);
    }
    private boolean drawImage(Canvas canvas,SampledLens optics,LensImage image,int opacity){
        return optics.draw(canvas,image,lens,corner,frost,curvature,density,origin[0],origin[1],screenW,screenH,opacity);
    }
    @Override public void getOutline(Outline outline){outline.setRoundRect(getBounds(),corner);outline.setAlpha(1);}
    @Override public void setAlpha(int value){alpha=value;invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
