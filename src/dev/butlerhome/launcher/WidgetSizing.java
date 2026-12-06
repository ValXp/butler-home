package dev.butlerhome.launcher;
import android.appwidget.AppWidgetProviderInfo;
import android.os.Build;

/** Public provider defaults translated to this launcher's square cells. No invented variants. */
final class WidgetSizing {
    static int[] preferred(HomeActivity activity,AppWidgetProviderInfo info){
        float density=activity.getResources().getDisplayMetrics().density;
        float cell=Math.max(1,activity.getResources().getConfiguration().screenWidthDp/4f);
        int w=Build.VERSION.SDK_INT>=31&&info.targetCellWidth>0?info.targetCellWidth:(int)Math.ceil(info.minWidth/density/cell);
        int h=Build.VERSION.SDK_INT>=31&&info.targetCellHeight>0?info.targetCellHeight:(int)Math.ceil(info.minHeight/density/cell);
        return new int[]{Math.max(1,Math.min(4,w)),Math.max(1,Math.min(6,h))};
    }
    static boolean fitSelected(HomeActivity activity,HomeStore.Stack stack){
        if(!stack.autoSize||stack.ids.isEmpty())return true;
        AppWidgetProviderInfo info=activity.widgets.manager.getAppWidgetInfo(stack.ids.get(Math.floorMod(stack.selected,stack.ids.size())));
        if(info==null)return true;int[] size=preferred(activity,info);return fit(activity,stack,size[0],size[1]);
    }
    static boolean fit(HomeActivity activity,HomeStore.Stack stack,int w,int h){
        int x=stack.x,y=stack.y;
        if(!activity.store.vacant(stack,stack.page,x,y,w,h)){int[] at=activity.store.findFree(stack,stack.page,w,h);if(at==null)return false;x=at[0];y=at[1];}
        if(stack.x!=x||stack.y!=y||stack.w!=w||stack.h!=h){stack.x=x;stack.y=y;stack.w=w;stack.h=h;activity.store.save();}return true;
    }
}
