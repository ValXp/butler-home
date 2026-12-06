package dev.butlerhome.launcher;

import android.appwidget.AppWidgetProviderInfo;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.text.Collator;
import java.util.*;
import java.util.function.Consumer;

/** Read-only provider previews. No IDs are allocated and preview controls cannot run. */
final class WidgetPicker {
    final LinearLayout view;final ListView list;final EditText search;
    final ArrayList<Entry> entries=new ArrayList<>();private final ArrayList<Entry> all=new ArrayList<>();
    private final HomeActivity activity;private final Consumer<AppWidgetProviderInfo> selected;
    static final class Entry {
        final AppWidgetProviderInfo provider;final String app,appKey,name,size;final long area;final int width,height;
        Entry(AppWidgetProviderInfo p,String a,String key,String n,String s,int w,int h){provider=p;app=a;appKey=key;name=n;size=s;width=w;height=h;area=w>0&&h>0?(long)w*h:Long.MAX_VALUE;}
        Entry header(){return new Entry(null,app,appKey,"","",0,0);}
    }
    WidgetPicker(HomeActivity a,List<AppWidgetProviderInfo> providers,Consumer<AppWidgetProviderInfo> choose){activity=a;selected=choose;float density=a.getResources().getDisplayMetrics().density;
        for(AppWidgetProviderInfo p:providers){String app=appName(p);String name=p.loadLabel(a.getPackageManager());int w=p.minWidth,h=p.minHeight;String size;
            if(Build.VERSION.SDK_INT>=31&&p.targetCellWidth>0&&p.targetCellHeight>0)size=p.targetCellWidth+" × "+p.targetCellHeight;
            else if(w>0&&h>0)size="Minimum "+Math.round(w/density)+" × "+Math.round(h/density)+" dp";
            else size="Size chosen by app";
            all.add(new Entry(p,app,p.provider.getPackageName(),name,size,w,h));}
        Collator collator=Collator.getInstance();all.sort((left,right)->{int order=collator.compare(left.app,right.app);if(order==0)order=left.appKey.compareTo(right.appKey);if(order==0)order=Long.compare(left.area,right.area);if(order==0)order=Integer.compare(left.width,right.width);if(order==0)order=Integer.compare(left.height,right.height);if(order==0)order=collator.compare(left.name,right.name);return order;});
        view=Style.col(a);view.setPadding(Style.dp(a,12),Style.dp(a,8),Style.dp(a,12),0);search=new EditText(a);search.setSingleLine(true);search.setHint("Search widgets");search.setTextSize(16);search.setTextColor(Style.INK);search.setHintTextColor(Style.MUTED);search.setBackground(a.glass.surface(26,LiquidGlass.CONTROL));Style.pad(search,14);view.addView(search,new LinearLayout.LayoutParams(-1,Style.dp(a,52)));
        list=new ListView(a);list.setDivider(null);list.setClipToPadding(false);list.setPadding(0,Style.dp(a,8),0,Style.dp(a,8));view.addView(list,new LinearLayout.LayoutParams(-1,Style.dp(a,420)));
        list.setAdapter(new BaseAdapter(){public int getCount(){return entries.size();}public Object getItem(int p){return entries.get(p);}public long getItemId(int p){return p;}public boolean areAllItemsEnabled(){return false;}public boolean isEnabled(int p){return entries.get(p).provider!=null;}
            public View getView(int position,View old,ViewGroup parent){return row(entries.get(position));}});
        list.setOnItemClickListener((p,v,n,id)->{Entry entry=entries.get(n);if(entry.provider!=null)selected.accept(entry.provider);});
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int x,int c,int n){}public void afterTextChanged(Editable s){}public void onTextChanged(CharSequence s,int x,int before,int count){filter(s.toString());}});filter("");
    }
    private String appName(AppWidgetProviderInfo p){try{return activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getReceiverInfo(p.provider,0).applicationInfo).toString();}catch(Exception e){return p.provider.getPackageName();}}
    void filter(String query){entries.clear();String group="",q=query.trim().toLowerCase(Locale.ROOT);for(Entry entry:all)if((entry.app+" "+entry.name+" "+entry.size+" "+entry.provider.provider.flattenToString()).toLowerCase(Locale.ROOT).contains(q)){if(!group.equals(entry.appKey)){entries.add(entry.header());group=entry.appKey;}entries.add(entry);}((BaseAdapter)list.getAdapter()).notifyDataSetChanged();list.setSelection(0);}
    private View row(Entry entry){LinearLayout row=Style.row(activity);row.setPadding(Style.dp(activity,4),Style.dp(activity,10),Style.dp(activity,4),Style.dp(activity,10));
        if(entry.provider==null){ImageView icon=new ImageView(activity);try{icon.setImageDrawable(activity.getPackageManager().getApplicationIcon(entry.appKey));}catch(Exception ignored){icon.setImageDrawable(activity.getPackageManager().getDefaultActivityIcon());}row.addView(icon,new LinearLayout.LayoutParams(Style.dp(activity,28),Style.dp(activity,28)));TextView app=Style.text(activity,entry.app,17,Style.INK);app.setTypeface(Typeface.create("sans-serif-medium",0));app.setPadding(Style.dp(activity,10),0,0,0);row.addView(app,new LinearLayout.LayoutParams(0,-2,1));row.setContentDescription(entry.app+" widgets");return row;}
        PreviewBox preview=new PreviewBox(activity,entry.provider);row.addView(preview,new LinearLayout.LayoutParams(Style.dp(activity,142),Style.dp(activity,116)));
        LinearLayout labels=Style.col(activity);labels.setPadding(Style.dp(activity,14),0,0,0);TextView name=Style.text(activity,entry.name,15,Style.INK);name.setMaxLines(3);labels.addView(name);Style.gap(labels,7);labels.addView(Style.text(activity,entry.size,13,Style.MUTED));if(preview.mode.equals("icon")){Style.gap(labels,6);labels.addView(Style.text(activity,"Preview not provided",11,Style.MUTED));}row.addView(labels,new LinearLayout.LayoutParams(0,-2,1));row.setContentDescription(entry.app+", "+entry.name+", "+entry.size);return row;}
    static final class PreviewBox extends FrameLayout {
        String mode="icon";private int naturalW,naturalH;private boolean layout;
        PreviewBox(Context c,AppWidgetProviderInfo provider){super(c);setBackground(Style.shape(c,0x55363a42,16));setClipChildren(true);setClipToPadding(true);setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if(Build.VERSION.SDK_INT>=31&&provider.previewLayout!=0){try{View preview=new RemoteViews(provider.provider.getPackageName(),provider.previewLayout).apply(c,this);addView(preview);naturalW=provider.minWidth>0?provider.minWidth:Style.dp(c,280);naturalH=provider.minHeight>0?provider.minHeight:Style.dp(c,160);naturalW=Math.max(1,Math.min(2048,naturalW));naturalH=Math.max(1,Math.min(2048,naturalH));layout=true;mode="layout";return;}catch(Exception ignored){removeAllViews();}}
            Drawable drawable=null;try{drawable=provider.loadPreviewImage(c,c.getResources().getDisplayMetrics().densityDpi);}catch(Exception ignored){}
            if(drawable!=null)mode="image";else try{drawable=provider.loadIcon(c,c.getResources().getDisplayMetrics().densityDpi);}catch(Exception ignored){}
            if(drawable==null)drawable=c.getPackageManager().getDefaultActivityIcon();ImageView image=new ImageView(c);image.setImageDrawable(drawable);image.setScaleType(ImageView.ScaleType.FIT_CENTER);int padding=Style.dp(c,mode.equals("icon")?32:6);image.setPadding(padding,padding,padding,padding);addView(image,new FrameLayout.LayoutParams(-1,-1));}
        @Override protected void onMeasure(int w,int h){if(!layout){super.onMeasure(w,h);return;}setMeasuredDimension(MeasureSpec.getSize(w),MeasureSpec.getSize(h));getChildAt(0).measure(MeasureSpec.makeMeasureSpec(naturalW,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(naturalH,MeasureSpec.EXACTLY));}
        @Override protected void onLayout(boolean ch,int l,int t,int r,int b){if(!layout){super.onLayout(ch,l,t,r,b);return;}View child=getChildAt(0);child.layout(0,0,naturalW,naturalH);float scale=Math.min(getWidth()/(float)naturalW,getHeight()/(float)naturalH);child.setPivotX(0);child.setPivotY(0);child.setScaleX(scale);child.setScaleY(scale);child.setTranslationX((getWidth()-naturalW*scale)/2);child.setTranslationY((getHeight()-naturalH*scale)/2);}
        @Override public boolean onInterceptTouchEvent(MotionEvent event){return true;}
        @Override public boolean onTouchEvent(MotionEvent event){return false;}
    }
}
