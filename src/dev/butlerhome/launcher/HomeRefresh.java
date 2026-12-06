package dev.butlerhome.launcher;

import android.app.Activity;
import android.os.*;
import android.view.*;

/** A rate preference for active motion; no mode/resolution lock or idle draw loop. */
final class HomeRefresh {
    private final Window window;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final float rate;
    private boolean active,requested;
    private long until;
    private final Runnable release=new Runnable(){public void run(){
        long remaining=until-SystemClock.uptimeMillis();
        if(active&&remaining>0){main.postDelayed(this,remaining);return;}
        set(false);
    }};
    HomeRefresh(Activity activity,View...movingViews){
        window=activity.getWindow();
        rate=preferredRate(activity.getDisplay());
        // ViewGroup votes do not propagate: vote on each surface that redraws.
        if(Build.VERSION.SDK_INT>=35)for(View view:movingViews)view.setRequestedFrameRate(rate);
    }
    static float preferredRate(Display display){
        if(Build.VERSION.SDK_INT>=34)return 120f;
        if(display==null)return 0f;
        Display.Mode current=display.getMode();float best=0f;
        for(Display.Mode mode:display.getSupportedModes()){
            if(mode.getPhysicalWidth()!=current.getPhysicalWidth()||mode.getPhysicalHeight()!=current.getPhysicalHeight())continue;
            float hz=mode.getRefreshRate();if(hz<=120.5f&&hz>best)best=hz;
        }
        return best;
    }
    void resume(){active=true;motion(500);}
    void pause(){active=false;until=0;main.removeCallbacks(release);set(false);}
    void motion(long tailMs){
        if(!active||rate<=0)return;
        until=Math.max(until,SystemClock.uptimeMillis()+tailMs);
        if(!requested){set(true);main.postDelayed(release,tailMs);}
    }
    private void set(boolean enabled){
        if(requested==enabled)return;requested=enabled;
        WindowManager.LayoutParams params=window.getAttributes();
        params.preferredRefreshRate=enabled?rate:0f;window.setAttributes(params);
    }
}
