package dev.butlerhome.launcher;

import android.content.*;
import android.content.pm.*;
import android.content.res.*;
import android.graphics.drawable.*;
import android.os.*;
import java.util.*;

/** One process-local complete catalog. Never retains a View, Activity or provider. */
final class HomeArtworkCache {
    private static boolean initialized;
    private static long epoch;
    private static Snapshot snapshot;
    private static final ArrayList<java.lang.ref.WeakReference<Runnable>> listeners=new ArrayList<>();
    private static final int RESOURCE_CHANGES=ActivityInfo.CONFIG_ASSETS_PATHS|ActivityInfo.CONFIG_COLOR_MODE
            |ActivityInfo.CONFIG_DENSITY|ActivityInfo.CONFIG_FONT_SCALE|ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT
            |ActivityInfo.CONFIG_GRAMMATICAL_GENDER|ActivityInfo.CONFIG_KEYBOARD|ActivityInfo.CONFIG_KEYBOARD_HIDDEN
            |ActivityInfo.CONFIG_LAYOUT_DIRECTION|ActivityInfo.CONFIG_LOCALE|ActivityInfo.CONFIG_MCC|ActivityInfo.CONFIG_MNC
            |ActivityInfo.CONFIG_NAVIGATION|ActivityInfo.CONFIG_ORIENTATION|ActivityInfo.CONFIG_SCREEN_LAYOUT
            |ActivityInfo.CONFIG_SCREEN_SIZE|ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE|ActivityInfo.CONFIG_TOUCHSCREEN|ActivityInfo.CONFIG_UI_MODE;
    static final class Snapshot {
        final Configuration configuration;
        final String signature;
        final Map<String,String> labels;
        final Map<String,Drawable.ConstantState> icons;
        Snapshot(Configuration configuration,String signature,Map<String,String> labels,Map<String,Drawable.ConstantState> icons){
            this.configuration=new Configuration(configuration);
            this.labels=Collections.unmodifiableMap(new HashMap<>(labels));
            HashMap<String,Drawable.ConstantState> ready=new HashMap<>();
            for(Map.Entry<String,Drawable.ConstantState> entry:icons.entrySet()){
                if(IconArtwork.reusable(entry.getValue()))ready.put(entry.getKey(),entry.getValue());
            }
            this.icons=Collections.unmodifiableMap(ready);
            // Unsupported/mutable fallback art is intentionally not retained. It
            // must be discovered again, not become a permanent missing placeholder.
            this.signature=ready.keySet().containsAll(labels.keySet())?signature:"";
        }
        Snapshot(Snapshot previous,String key,Drawable.ConstantState artwork){
            configuration=previous.configuration;labels=previous.labels;
            HashMap<String,Drawable.ConstantState> ready=new HashMap<>(previous.icons);
            if(IconArtwork.reusable(artwork))ready.put(key,artwork);else ready.remove(key);
            icons=Collections.unmodifiableMap(ready);
            signature=ready.keySet().containsAll(labels.keySet())?previous.signature:"";
        }
    }
    // All access and callbacks run on main. The worker receives only an epoch value.
    static void initialize(Context context){
        if(initialized)return;initialized=true;
        Context app=context.getApplicationContext();
        app.getSystemService(LauncherApps.class).registerCallback(new LauncherApps.Callback(){
            public void onPackageRemoved(String p,UserHandle u){changed();}
            public void onPackageAdded(String p,UserHandle u){changed();}
            public void onPackageChanged(String p,UserHandle u){changed();}
            public void onPackagesAvailable(String[] p,UserHandle u,boolean replacing){changed();}
            public void onPackagesUnavailable(String[] p,UserHandle u,boolean replacing){changed();}
            public void onPackagesSuspended(String[] p,UserHandle u){changed();}
            public void onPackagesUnsuspended(String[] p,UserHandle u){changed();}
        },new Handler(Looper.getMainLooper()));
        app.registerComponentCallbacks(new ComponentCallbacks(){
            public void onConfigurationChanged(Configuration configuration){changed();}
            public void onLowMemory(){invalidate();}
        });
    }
    static long epoch(){return epoch;}
    static void invalidate(){epoch++;snapshot=null;}
    static void subscribe(Runnable listener){listeners.add(new java.lang.ref.WeakReference<>(listener));}
    static void unsubscribe(Runnable listener){listeners.removeIf(ref->ref.get()==null||ref.get()==listener);}
    private static void changed(){
        // One observer orders invalidation before each Activity's reload ticket.
        invalidate();listeners.removeIf(ref->ref.get()==null);
        for(java.lang.ref.WeakReference<Runnable> ref:new ArrayList<>(listeners)){Runnable listener=ref.get();if(listener!=null)listener.run();}
    }
    static Snapshot get(Resources resources){
        if(snapshot==null||(snapshot.configuration.diff(resources.getConfiguration())&RESOURCE_CHANGES)!=0)return null;
        return snapshot;
    }
    static void publish(long expectedEpoch,Snapshot ready){
        if(expectedEpoch==epoch)snapshot=ready;
    }
    static void update(Resources resources,long expectedEpoch,String key,Drawable.ConstantState artwork){
        if(expectedEpoch==epoch&&get(resources)!=null)snapshot=new Snapshot(snapshot,key,artwork);
    }
}
