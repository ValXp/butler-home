package dev.butlerhome.launcher;
import android.graphics.Bitmap;
/** Owned image input only. The caller retains the original; no capture or wallpaper read. */
final class LensImage {
    final Bitmap sharp,frosted;
    private LensImage(Bitmap a,Bitmap b){sharp=a;frosted=b;}
    static LensImage prepare(Bitmap original,float density,int screenWidth){
        float scale=Math.min(1,Math.min(512f/original.getWidth(),1280f/original.getHeight()));int width=Math.max(1,Math.round(original.getWidth()*scale)),height=Math.max(1,Math.round(original.getHeight()*scale));
        Bitmap scaled=Bitmap.createScaledBitmap(original,width,height,true);int[] pixels=new int[width*height];scaled.getPixels(pixels,0,width,0,0,width,height);
        int radius=Math.max(1,Math.round(12*density*width/Math.max(1,screenWidth)));BoxBlur.blur(pixels,width,height,radius);
        Bitmap blurred=Bitmap.createBitmap(pixels,width,height,Bitmap.Config.ARGB_8888);if(scaled!=original)scaled.recycle();return new LensImage(original,blurred);
    }
}
