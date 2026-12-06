package dev.butlerhome.launcher;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Cheap cold-only artwork; keeps the saved app's geometry, name and tap target. */
final class PendingIcon extends Drawable {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String initial;
    private final int size;
    private int alpha=255;
    PendingIcon(Context context,String label){
        size=Style.dp(context,68);
        String text=label.trim();initial=text.isEmpty()?"?":new String(Character.toChars(Character.toUpperCase(text.codePointAt(0))));
        paint.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
    }
    @Override public int getIntrinsicWidth(){return size;}
    @Override public int getIntrinsicHeight(){return size;}
    @Override public void draw(Canvas canvas){
        Rect bounds=getBounds();float side=Math.min(bounds.width(),bounds.height());
        RectF box=new RectF(bounds.exactCenterX()-side/2,bounds.exactCenterY()-side/2,bounds.exactCenterX()+side/2,bounds.exactCenterY()+side/2);
        paint.setColor(0xff34494c);paint.setAlpha(alpha);canvas.drawRoundRect(box,side*.23f,side*.23f,paint);
        paint.setColor(0xffe7eeee);paint.setAlpha(alpha);paint.setTextSize(side*.48f);
        canvas.drawText(initial,box.centerX(),box.centerY()-(paint.ascent()+paint.descent())/2,paint);
    }
    @Override public void setAlpha(int alpha){this.alpha=alpha;invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
