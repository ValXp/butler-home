package dev.butlerhome.launcher;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;

/** Rasterize the already-badged/masked launcher drawable away from view drawing. */
final class IconArtwork {
    static final int DRAWER_DP=48,DOCK_DP=68; // Largest supported 200% dock icon.
    private static class BitmapState extends Drawable.ConstantState {
        final Drawable.ConstantState bitmap;final boolean immutable;
        BitmapState(Drawable.ConstantState bitmap,boolean immutable){this.bitmap=bitmap;this.immutable=immutable;}
        public Drawable newDrawable(){return bitmap.newDrawable();}
        public Drawable newDrawable(android.content.res.Resources resources){return bitmap.newDrawable(resources);}
        public Drawable newDrawable(android.content.res.Resources resources,android.content.res.Resources.Theme theme){return bitmap.newDrawable(resources,theme);}
        public boolean canApplyTheme(){return bitmap.canApplyTheme();}
        public int getChangingConfigurations(){return bitmap.getChangingConfigurations();}
    }
    private static final class RasterState extends BitmapState {
        final int dp;
        RasterState(Drawable.ConstantState bitmap,int dp){super(bitmap,true);this.dp=dp;}
    }
    static boolean reusable(Drawable.ConstantState state){return state instanceof BitmapState&&((BitmapState)state).immutable;}
    static int sizeDp(Drawable.ConstantState state){return state instanceof RasterState?((RasterState)state).dp:Integer.MAX_VALUE;}
    static Drawable.ConstantState raster(Context context,Drawable source,int dp,boolean prepare){
        // Bitmap artwork is already cheap to draw; retain its original sampling.
        if(source instanceof BitmapDrawable){
            Bitmap bitmap=((BitmapDrawable)source).getBitmap();
            if(prepare)bitmap.prepareToDraw();
            return new BitmapState(source.getConstantState(),!bitmap.isMutable());
        }
        int size=Style.dp(context,dp),density=context.getResources().getDisplayMetrics().densityDpi;
        Bitmap buffer=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);buffer.setDensity(density);
        try{
            Canvas canvas=new Canvas(buffer);
            int width=source.getIntrinsicWidth(),height=source.getIntrinsicHeight();
            if(width<=0||height<=0){width=size;height=size;}
            // Match ImageView FIT_CENTER: retain intrinsic bounds and transform
            // the canvas. Resizing adaptive/vector bounds changes their edge raster.
            source.setBounds(0,0,width,height);
            Matrix fit=new Matrix();fit.setRectToRect(new RectF(0,0,width,height),new RectF(0,0,size,size),Matrix.ScaleToFit.CENTER);
            canvas.concat(fit);source.draw(canvas);
            Bitmap pixels=buffer.copy(Bitmap.Config.ARGB_8888,false);
            if(prepare)pixels.prepareToDraw();
            return new RasterState(new BitmapDrawable(context.getResources(),pixels).getConstantState(),dp);
        }catch(RuntimeException unsupported){
            // An unusual hardware-only drawable must not discard the whole catalog.
            android.util.Log.w("ButlerHome","Icon raster fallback",unsupported);return source.getConstantState();
        }finally{buffer.recycle();}
    }
}
