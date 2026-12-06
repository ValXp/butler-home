package dev.butlerhome.launcher;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.*;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.function.Consumer;

/** Activity-owned material state. Only user input and system blur events cause updates. */
final class Glass {
    private final Context context;
    private final SharedPreferences prefs;
    private final ArrayList<WeakReference<LiquidGlass>> surfaces=new ArrayList<>();
    private final ArrayList<WindowMaterial> windows=new ArrayList<>();
    static final int DEFAULT_CURVATURE=35;
    private int frost,curvature;private LensImage backdrop;private int backdropW,backdropH,backdropGeneration;
    private final java.util.concurrent.ExecutorService imageWorker=java.util.concurrent.Executors.newSingleThreadExecutor();
    void backdrop(android.graphics.Bitmap image,int width,int height){int ticket=++backdropGeneration;backdropW=width;backdropH=height;
        if(image==null){applyBackdrop(null);return;}
        imageWorker.execute(()->{LensImage prepared=LensImage.prepare(image,context.getResources().getDisplayMetrics().density,width);context.getMainExecutor().execute(()->{if(ticket==backdropGeneration)applyBackdrop(prepared);});});
    }
    void fadeFrom(LensImage old,float progress){
        for(WeakReference<LiquidGlass> ref:surfaces){LiquidGlass surface=ref.get();if(surface!=null)surface.fadeFrom(old,progress);}
    }
    void preparedBackdrop(LensImage image,int width,int height){++backdropGeneration;backdropW=width;backdropH=height;applyBackdrop(image);}
    private void applyBackdrop(LensImage image){backdrop=image;for(WeakReference<LiquidGlass> ref:surfaces){LiquidGlass surface=ref.get();if(surface!=null)surface.backdrop(image,backdropW,backdropH);}}
    void close(){++backdropGeneration;imageWorker.shutdownNow();backdrop=null;}
    Glass(Context c){context=c;prefs=c.getSharedPreferences("appearance",0);frost=Math.max(0,Math.min(100,prefs.getInt("frost",55)));curvature=Math.max(0,Math.min(100,prefs.getInt("curvature",DEFAULT_CURVATURE)));}
    int curvature(){return curvature;}
    void setCurvature(int value){
        curvature=Math.max(0,Math.min(100,value));
        prefs.edit().putInt("curvature",curvature).apply();
        surfaces.removeIf(ref->{LiquidGlass d=ref.get();if(d==null)return true;d.curvature(curvature);return false;});
    }
    int frost(){return frost;}
    boolean hasBackdrop(){return backdrop!=null;}
    boolean persist(){return prefs.edit().putInt("frost",frost).putInt("curvature",curvature).commit();}
    LiquidGlass surface(int radius,int kind){surfaces.removeIf(ref->ref.get()==null);LiquidGlass d=new LiquidGlass(context,radius,kind);d.material(frost,false);d.curvature(curvature);d.backdrop(backdrop,backdropW,backdropH);surfaces.add(new WeakReference<>(d));return d;}
    void setFrost(int value){
        value=Math.max(0,Math.min(100,value));if(value==frost)return;frost=value;
        // apply updates memory immediately and coalesces asynchronous disk writes during a drag.
        prefs.edit().putInt("frost",frost).apply();
        surfaces.removeIf(ref->{LiquidGlass d=ref.get();if(d==null)return true;d.material(frost,false);return false;});
        for(WindowMaterial window:windows)window.update();
    }
    void prepare(AlertDialog dialog){new WindowMaterial(dialog.getWindow(),LiquidGlass.PANEL,32,true);}
    final class WindowMaterial implements View.OnAttachStateChangeListener {
        final Window window;final WindowManager manager;
        final LiquidGlass background;final boolean modal;
        boolean blur,registered;
        final Consumer<Boolean> blurChanged=enabled->{blur=enabled;update();};
        WindowMaterial(Window w,int kind,int radius,boolean isModal){window=w;modal=isModal;background=surface(radius,kind);manager=context.getSystemService(WindowManager.class);
            w.setBackgroundDrawable(background);
            w.getDecorView().addOnAttachStateChangeListener(this);
            update();
        }
        @Override public void onViewAttachedToWindow(View view){
            windows.add(this);
            if(Build.VERSION.SDK_INT>=31){blur=manager.isCrossWindowBlurEnabled();manager.addCrossWindowBlurEnabledListener(context.getMainExecutor(),blurChanged);registered=true;}
            update();
        }
        @Override public void onViewDetachedFromWindow(View view){
            windows.remove(this);
            if(Build.VERSION.SDK_INT>=31&&registered){manager.removeCrossWindowBlurEnabledListener(blurChanged);registered=false;}
        }
        void update(){
            int radius=frost==0?0:Math.min(100,Math.round(8+frost*.8f));
            boolean active=blur&&radius>0;
            background.material(frost,active);
            if(Build.VERSION.SDK_INT>=31)window.setBackgroundBlurRadius(active?radius:0);
            if(modal)window.setDimAmount(active?.16f:.24f);
            if(!android.animation.ValueAnimator.areAnimatorsEnabled())window.setWindowAnimations(0);
        }
    }
    static final class Builder extends AlertDialog.Builder {
        private final Glass glass;
        Builder(HomeActivity activity){super(activity,R.style.GlassDialog);glass=activity.glass;}
        @Override public AlertDialog create(){AlertDialog dialog=super.create();glass.prepare(dialog);return dialog;}
    }
}
