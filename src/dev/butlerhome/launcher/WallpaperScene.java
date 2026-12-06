package dev.butlerhome.launcher;
import android.graphics.*;
import android.graphics.drawable.Drawable;
/** Fixed screen crop: keyboard resizing clips the scene instead of stretching its sampling map. */
final class WallpaperScene extends Drawable {
    final Bitmap bitmap;final RectF screen;final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
    WallpaperScene(Bitmap image,int width,int height){bitmap=image;screen=new RectF(0,0,width,height);}
    Bitmap previous;int mix=255;
    public void draw(Canvas canvas){
        if(previous!=null){paint.setAlpha(255);canvas.drawBitmap(previous,null,screen,paint);}
        paint.setAlpha(mix);canvas.drawBitmap(bitmap,null,screen,paint);
    }
    public void setAlpha(int alpha){mix=alpha;invalidateSelf();}
    public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
    public int getOpacity(){return PixelFormat.OPAQUE;}
}
