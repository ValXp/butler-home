package dev.butlerhome.launcher;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

final class Style {
    static final int INK=0xfff6f6f8,MUTED=0xffc6c6cd,ACCENT=0xffbdd9ff,CARD=0xd5393a40;
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static GradientDrawable shape(Context c,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;}
    static TextView text(Context c,String text,int size,int color){TextView t=new TextView(c);t.setText(text);t.setTextSize(size);t.setTextColor(color);t.setFontFeatureSettings("kern");return t;}
    static TextView title(Context c,String text,int size){TextView t=text(c,text,size,INK);t.setTypeface(Typeface.create("sans-serif-medium",0));return t;}
    static LinearLayout col(Context c){LinearLayout l=new LinearLayout(c);l.setOrientation(1);return l;}
    static LinearLayout row(Context c){LinearLayout l=new LinearLayout(c);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    static void pad(View v,int n){int d=dp(v.getContext(),n);v.setPadding(d,d,d,d);}
    static void gap(LinearLayout p,int h){p.addView(new View(p.getContext()),new LinearLayout.LayoutParams(1,dp(p.getContext(),h)));}
    static TextView button(Context c,String glyph,String label,Runnable action){TextView v=text(c,glyph,22,INK);v.setContentDescription(label);v.setGravity(Gravity.CENTER);v.setMinWidth(dp(c,48));v.setMinHeight(dp(c,48));v.setBackground(c instanceof HomeActivity?((HomeActivity)c).glass.surface(24,LiquidGlass.CONTROL):shape(c,CARD,24));v.setOnClickListener(w->action.run());return v;}
    static void toast(Context c,String text){Toast.makeText(c,text,Toast.LENGTH_SHORT).show();}
}
