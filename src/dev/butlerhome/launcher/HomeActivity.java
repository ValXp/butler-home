package dev.butlerhome.launcher;

import android.app.*;
import android.app.role.RoleManager;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.provider.Settings;
import android.text.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;

public class HomeActivity extends Activity {
    Glass glass;private GlassDock glassDock;private HomeReturnDiagnostics returnDiagnostics;
    private LiquidGlass drawerGlass, searchGlass;
    WallpaperRotation rotation;private String wallpaperFrame="";
    private static final long HOME_IDLE_MS=1000;
    private final Runnable rotationTick=this::requestRotation;
    private final Runnable settleWallpaper=this::openWallpaperGate;
    private boolean drewSinceResume, touching, rotationRequested, refreshInFlight;
    private volatile boolean wallpaperReady;
    private boolean catalogDirty=true, jobScheduleChecked;
    HomeStore store;Pages pages;WidgetPanel widgets;private WidgetPageEntry widgetPageEntry;GridSurface homeGrid,widgetGrid;boolean editing;
    private WidgetWeatherLocation weatherLocation;
    private boolean resumed;
    private FrameLayout root,dockLayer;private LinearLayout dock,editBar;private HorizontalScrollView dockScroll;
    private AppDropTargets dropTargets;
    private boolean editingBeforeAppDrag;
    private static final int REQUEST_UNINSTALL=81;
    private String uninstallPackage;
    private static final String DOCK_SIZE_PREF="dockSizePercent";
    private static final int[] DOCK_SIZES={100,115,130,150,175,200};
    private int dockSizePercent,dockHeight,dockIconSize,preferredDockSlotWidth,dockSlotWidth;
    private boolean dockHasContent;private AlertDialog appearanceDialog;
    private WallpaperManager wallpaper;private int wallpaperGeneration;
    private final SystemBarShade systemBarShade=new SystemBarShade();
    private final WallpaperManager.OnColorsChangedListener wallpaperColors=(colors,which)->{if(wallpaperFrame.isEmpty()&&(which&WallpaperManager.FLAG_SYSTEM)!=0){wallpaperGeneration++;updateSystemBars(colors);}};
    private EditText search;private ListView list;private TextView letterBubble;private AlphabetRail rail;private float letterTouchY,letterListDownY;
    private Bundle drawerStateToRestore;
    private int[] rowHeights=new int[0];private int letterRowsWidth,letterJumpGeneration,letterMeasureGeneration;private boolean letterSpacing;
    private DrawerRow measureRow;
    private final int[] sectionStart=new int[AlphabetRail.LETTERS.length()+1];
    private final float[] dragRows=new float[AlphabetRail.LETTERS.length()+2];
    private int pendingPosition,pendingOffset,pendingGeneration;
    private boolean paddingLayoutPending;
    private int refineGeneration=-1,refineRow;
    private float refineProgress;
    private final ViewTreeObserver.OnGlobalLayoutListener applyLetterSelection=()->{
        list.getViewTreeObserver().removeOnGlobalLayoutListener(this.applyLetterSelection);
        paddingLayoutPending=false;
        if(pendingGeneration==letterJumpGeneration)list.setSelectionFromTop(pendingPosition,pendingOffset);
    };
    private PrecomputedText.Params drawerTextParams;
    private HomeRefresh highRefresh;
    private final Handler main=new Handler(Looper.getMainLooper());private final Runnable hideLetter=()->{if(letterBubble!=null)letterBubble.setVisibility(View.INVISIBLE);};
    private final ArrayList<LauncherActivityInfo> apps=new ArrayList<>(),filtered=new ArrayList<>();
    private final HashMap<String,Drawable.ConstantState> icons=new HashMap<>();
    private Drawable.ConstantState placeholderIcon;
    private final HashMap<String,AppText> appText=new HashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<ComponentName,String> componentIds=new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ConcurrentHashMap<String,Integer> rasterDp=new java.util.concurrent.ConcurrentHashMap<>();
    private final HashMap<String,Integer> dockRasterQueued=new HashMap<>();
    private long artworkEpoch;
    private final WeakHashMap<ImageView,String> appImages=new WeakHashMap<>();
    private static final class AppText {
        final String label,search,initial;
        PrecomputedText rendered;
        AppText(String value){label=value;search=value.toLowerCase(Locale.getDefault());String trimmed=value.trim();String first=trimmed.isEmpty()?"#":trimmed.substring(0,1).toUpperCase(Locale.getDefault());initial=first.length()==1&&first.charAt(0)>='A'&&first.charAt(0)<='Z'?first:"#";}
    }
    private final ExecutorService loader=Executors.newSingleThreadExecutor();
    private LauncherApps launcher;private BaseAdapter adapter;private boolean started;private volatile int generation;private String catalogSignature="";
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener rotationChanged=(prefs,key)->{if("file".equals(key)&&started){requestRotation();}};
    static final class DragItem {final String component;final HomeStore.Placement placement;DragItem(String c,HomeStore.Placement p){component=c;placement=p;}}
    private final Runnable catalogChanged=()->{catalogSignature="";reload();};
    @Override public void onCreate(Bundle state){long diagnosticBegan=SystemClock.elapsedRealtimeNanos(),diagnosticWall=System.currentTimeMillis();super.onCreate(state);returnDiagnostics=new HomeReturnDiagnostics(this,diagnosticBegan,diagnosticWall);glass=new Glass(this);store=new HomeStore(this);launcher=getApplicationContext().getSystemService(LauncherApps.class);widgets=new WidgetPanel(this,store);widgetPageEntry=new WidgetPageEntry(widgets.manager,loader);
        weatherLocation=new WidgetWeatherLocation(this,widgets.manager);
        getWindow().setStatusBarColor(Color.TRANSPARENT);getWindow().setNavigationBarColor(Color.TRANSPARENT);getWindow().setDecorFitsSystemWindows(false);
        root=new FrameLayout(this);root.setFocusableInTouchMode(true);root.requestFocus();setContentView(root);root.setOnApplyWindowInsetsListener((v,in)->{Insets i=in.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.ime());v.setPadding(i.left,i.top,i.right,i.bottom);Insets bars=in.getInsets(WindowInsets.Type.systemBars());if(pages!=null)pages.keyboardInset(Math.max(0,i.bottom-bars.bottom));systemBarShade.top=bars.top;systemBarShade.bottom=bars.bottom;systemBarShade.invalidateSelf();return in;});
        wallpaper=getSystemService(WallpaperManager.class);rotation=new WallpaperRotation(this);
        root.setForeground(systemBarShade);
        root.getViewTreeObserver().addOnDrawListener(()->{
            if(resumed&&!drewSinceResume){
                drewSinceResume=true;
                armWallpaperGate();
            }
        });
        HomeArtworkCache.initialize(getApplicationContext());
        HomeArtworkCache.subscribe(catalogChanged);
        pages=new Pages(this);root.addView(pages,new FrameLayout.LayoutParams(-1,-1));
        widgetGrid=new GridSurface(this,0);homeGrid=new GridSurface(this,1);
        pages.addView(new GridSurface.WidgetScroll(this,widgetGrid));pages.addView(homeGrid);pages.addView(appPage());dockLayer=new FrameLayout(this);pages.addView(dockLayer);pages.changed=()->{syncWidgetVisibility();syncEditBar();if(pages.page!=2){hideKeyboard();clearLetterSpacing();}positionDock();};pages.scrolled=()->{if(highRefresh!=null)highRefresh.motion(350);positionDock();if(pages.drawerProgress()>0)invalidateDrawerGlass();};
        editBar=Style.row(this);editBar.setBackground(glass.surface(28,LiquidGlass.CONTROL));Style.pad(editBar,6);
        addEditButton("+","Add widget",()->newWidget());addEditButton("Apps","Find apps to add",()->pages.show(2,true));addEditButton("Dock","Choose dock apps",this::chooseDock);addEditButton("⋯","Launcher settings",this::settings);addEditButton("Done","Done editing",()->setEditing(false));
        FrameLayout.LayoutParams bar=new FrameLayout.LayoutParams(-1,Style.dp(this,56),Gravity.TOP);bar.setMargins(Style.dp(this,12),Style.dp(this,4),Style.dp(this,12),0);root.addView(editBar,bar);
        dropTargets=new AppDropTargets(this);
        root.addView(dropTargets,new FrameLayout.LayoutParams(bar));
        if(state!=null)uninstallPackage=state.getString("uninstallPackage");
        dockScroll=new HorizontalScrollView(this){@Override public boolean dispatchTouchEvent(MotionEvent event){return glassDock!=null&&glassDock.interactive()&&super.dispatchTouchEvent(event);}};dockScroll.setHorizontalScrollBarEnabled(false);dockScroll.setFillViewport(true);dockScroll.setPadding(0,0,0,0);
        dock=Style.row(this);dock.setGravity(Gravity.CENTER_VERTICAL);
        dockSizePercent=store.prefs.getInt(DOCK_SIZE_PREF,GlassDock.DEFAULT_SIZE_PERCENT);
        if(Arrays.binarySearch(DOCK_SIZES,dockSizePercent)<0)dockSizePercent=GlassDock.DEFAULT_SIZE_PERCENT;
        dockScroll.addView(dock,new FrameLayout.LayoutParams(-2,-1));glassDock=new GlassDock(this,dockScroll,dockLayer);
        highRefresh=new HomeRefresh(this,root,pages,list,dockScroll,rail,search);
        root.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus,newFocus)->{
            if(newFocus!=null&&newFocus!=search&&newFocus.onCheckIsTextEditor())pages.widgetKeyboard();
        });
        // Includes nested native widget/ListView flings after the finger lifts.
        root.getViewTreeObserver().addOnScrollChangedListener(()->highRefresh.motion(350));
        pages.addOnLayoutChangeListener((v,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom)->{
            if(right-left!=oldRight-oldLeft)positionDock();
        });
        RetainedHome retained=(RetainedHome)getLastNonConfigurationInstance();
        if(retained!=null&&retained.artworkEpoch==HomeArtworkCache.epoch()&&retained.configuration.equals(getResources().getConfiguration())){apps.addAll(retained.apps);appText.putAll(retained.text);icons.putAll(retained.icons);catalogSignature=retained.signature;}
        artworkEpoch=HomeArtworkCache.epoch();
        if(icons.isEmpty()){
            HomeArtworkCache.Snapshot ready=HomeArtworkCache.get(getResources());
            if(ready!=null){icons.putAll(ready.icons);catalogSignature=ready.signature;for(Map.Entry<String,String> entry:ready.labels.entrySet())appText.put(entry.getKey(),new AppText(entry.getValue()));}
        }
        returnDiagnostics.attach(root,dockScroll,dock,()->store.dock.size());renderLayout();
        if(state!=null){
            pages.page=Math.max(0,Math.min(2,state.getInt("page",1)));
            Bundle drawerState=state.getBundle("drawer");
            if(pages.page==2&&drawerState!=null){
                search.setText(drawerState.getString("query",""));
                drawerStateToRestore=drawerState;
            }
        }
        if(retained!=null){
            if(!apps.isEmpty()){
                filter();
                restoreDrawerViewport();
            }
            if(retained.wallpaper!=null){
                showWallpaper(retained.wallpaper,retained.previous,retained.playTime);
                if(wallpaperFade!=null)wallpaperFade.pause();
            }
        }
        if(Build.VERSION.SDK_INT>=33)getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,this::back);
        returnDiagnostics.leave("create",diagnosticBegan);
    }
    private void addEditButton(String text,String label,Runnable action){TextView b=Style.button(this,text,label,action);b.setTextSize(text.length()>1?14:23);b.setBackground(null);editBar.addView(b,new LinearLayout.LayoutParams(0,-1,1));}
    void setEditing(boolean on){if(editing==on)return;editing=on;hideKeyboard();renderLayout();}
    void syncEditBar(){
        if(editBar==null||dropTargets==null)return;
        boolean widgetPage=pages.page==0,show=editing&&dropTargets.getVisibility()!=View.VISIBLE;
        editBar.setVisibility(show?View.VISIBLE:View.GONE);
        editBar.getChildAt(1).setVisibility(widgetPage?View.GONE:View.VISIBLE);editBar.getChildAt(2).setVisibility(widgetPage?View.GONE:View.VISIBLE);
        FrameLayout.LayoutParams at=(FrameLayout.LayoutParams)editBar.getLayoutParams();
        int width=widgetPage?Math.min(Style.dp(this,252),getResources().getDisplayMetrics().widthPixels-Style.dp(this,24)):-1;
        int gravity=widgetPage?Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL:Gravity.TOP;
        if(at.width!=width||at.gravity!=gravity){at.width=width;at.gravity=gravity;at.setMargins(Style.dp(this,12),widgetPage?0:Style.dp(this,4),Style.dp(this,12),widgetPage?Style.dp(this,12):0);editBar.setLayoutParams(at);}
        FrameLayout.LayoutParams pageAt=(FrameLayout.LayoutParams)pages.getLayoutParams();int top=editing&&!widgetPage?Style.dp(this,66):0;
        if(pageAt.topMargin!=top||pageAt.bottomMargin!=0){pageAt.topMargin=top;pageAt.bottomMargin=0;pages.setLayoutParams(pageAt);}
        widgetGrid.editorClearance(widgetPage&&show?Style.dp(this,80):0);
    }
    void renderLayout(){if(homeGrid==null)return;syncWidgetVisibility();for(HomeStore.Stack stack:store.stacks)WidgetSizing.fitSelected(this,stack);syncEditBar();renderDock();
        homeGrid.render();widgetGrid.render();}
    void syncSelectedWidget(HomeStore.Stack stack){
        if(android.os.Build.VERSION.SDK_INT>=31&&!stack.ids.isEmpty()){
            android.appwidget.AppWidgetProviderInfo info=widgets.manager.getAppWidgetInfo(stack.ids.get(stack.selected));
            stack.maxHostHeightPx=info==null?0:info.maxResizeHeight;
            widgetGrid.requestLayout();
        }
        syncWidgetVisibility();
    }
    private boolean energyVisible;
    private final Runnable visibleEnergyTick=new Runnable() {
        @Override public void run() {
            if(!energyVisible)return;
            sendBroadcast(new Intent(Companion.PACKAGE + ".REFRESH_VISIBLE_ENERGY")
                .setComponent(new ComponentName(Companion.PACKAGE,Companion.PACKAGE + ".LauncherActionReceiver"))
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND));
            main.postDelayed(this,60000);
        }
    };
    void syncWidgetVisibility(){
        if (!Companion.ENABLED) return;
        boolean showing=started&&pages.page==0;
        boolean focused=hasWindowFocus();
        widgetPageEntry.sync(showing,focused,store.stacks);
        weatherLocation.sync(showing&&resumed,focused,store.stacks);
        // Only the selected Energy widget keeps its existing while-visible cadence.
        boolean visible=false;
        if(showing&&focused)for(HomeStore.Stack stack:store.stacks){
            if(stack.page!=0||stack.ids.isEmpty())continue;
            android.appwidget.AppWidgetProviderInfo info=widgets.manager.getAppWidgetInfo(stack.ids.get(Math.floorMod(stack.selected,stack.ids.size())));
            if(info!=null&&((Companion.PACKAGE + ".EnergyWidget").equals(info.provider.getClassName())||
                (Companion.PACKAGE + ".EnergyWideWidget").equals(info.provider.getClassName()))){visible=true;break;}
        }
        if(energyVisible==visible)return;
        energyVisible=visible;main.removeCallbacks(visibleEnergyTick);
        if(visible)main.postDelayed(visibleEnergyTick,60000);
    }
    private void newWidget(){int page=pages.page==0?0:1;HomeStore.Stack stack=store.addStack(page);if(stack==null){Style.toast(this,"No room for a widget here");return;}renderLayout();widgets.pick(stack);}
    private void invalidateDrawerGlass(){
        drawerGlass.invalidateSelf();
        searchGlass.invalidateSelf();
    }
    private View appPage(){
        FrameLayout frame=new FrameLayout(this);
        frame.setOnClickListener(v->pages.show(1,true));
        FrameLayout body=new FrameLayout(this);
        drawerGlass=glass.surface(32,LiquidGlass.DRAWER);
        body.setBackground(drawerGlass);
        body.setClipToOutline(true);
        body.setClickable(true);
        FrameLayout.LayoutParams panelAt=new FrameLayout.LayoutParams(-1,-1);
        panelAt.rightMargin=Style.dp(this,14);
        panelAt.bottomMargin=Style.dp(this,60);
        frame.addView(body,panelAt);
        // Keep the wallpaper lens anchored when a long query scrolls inside the field.
        FrameLayout searchPill=new FrameLayout(this);
        searchGlass=glass.surface(26,LiquidGlass.DRAWER);
        searchPill.setBackground(searchGlass);
        search=new EditText(this);search.setSingleLine(true);search.setTextSize(17);search.setTextColor(Style.INK);search.setHintTextColor(Style.MUTED);search.setHint("Search apps");
        search.setBackground(null);
        search.setShadowLayer(3,0,1,0xff000000);
        Style.pad(search,14);
        searchPill.addView(search,new FrameLayout.LayoutParams(-1,-1));
        list=new ListView(this);list.setDivider(null);list.setVerticalScrollBarEnabled(false);
        // The first row starts inset, but scrolling rows draw up to the glass outline.
        list.setPadding(0,Style.dp(this,12),0,Style.dp(this,8));list.setClipToPadding(false);
        FrameLayout.LayoutParams rowsAt=new FrameLayout.LayoutParams(-1,-1);
        rowsAt.setMargins(Style.dp(this,8),0,Style.dp(this,50),0);
        body.addView(list,rowsAt);
        adapter=new BaseAdapter(){public int getCount(){return filtered.size();}public Object getItem(int p){return filtered.get(p);}public long getItemId(int p){return p;}
            public View getView(int p,View old,ViewGroup parent){return drawerRow(p,true,old);}};
        list.setAdapter(adapter);list.setOnItemClickListener((p,v,pos,id)->launch(filtered.get(pos)));
        measureRow=new DrawerRow();drawerTextParams=measureRow.metrics;
        list.setOnItemLongClickListener((p,v,pos,rowId)->beginAppDrag(v,new DragItem(id(filtered.get(pos)),null)));
        rail=new AlphabetRail(this,this::scrubLetter,()->main.postDelayed(hideLetter,350));
        rail.cancel=()->{++letterJumpGeneration;hideLetter.run();};
        list.setOnTouchListener((v,event)->{if(event.getActionMasked()==MotionEvent.ACTION_DOWN)letterListDownY=event.getY();else if(event.getActionMasked()==MotionEvent.ACTION_MOVE&&Math.abs(event.getY()-letterListDownY)>ViewConfiguration.get(this).getScaledTouchSlop())clearLetterSpacing();return false;});
        // The glyphs stay inset while the hit area reaches the physical right edge.
        FrameLayout.LayoutParams railAt=new FrameLayout.LayoutParams(Style.dp(this,64),-1,Gravity.RIGHT);
        railAt.topMargin=Style.dp(this,12);railAt.bottomMargin=panelAt.bottomMargin+Style.dp(this,12);
        frame.addView(rail,railAt);
        FrameLayout.LayoutParams searchAt=new FrameLayout.LayoutParams(-1,Style.dp(this,52),Gravity.BOTTOM);
        searchAt.rightMargin=panelAt.rightMargin;
        frame.addView(searchPill,searchAt);
        list.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol)measureLetterRows();});
        list.getViewTreeObserver().addOnGlobalLayoutListener(this::refineScrubPosition);
        frame.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB)->invalidateDrawerGlass());
        int badge=Style.dp(this,48);
        letterBubble=Style.text(this,"",26,Style.INK);
        letterBubble.setGravity(Gravity.CENTER);
        letterBubble.setBackground(glass.surface(18,LiquidGlass.CONTROL));
        letterBubble.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        letterBubble.setVisibility(View.INVISIBLE);
        root.addView(letterBubble,new FrameLayout.LayoutParams(badge,badge,Gravity.TOP|Gravity.LEFT));
        int[] paneLocation=new int[2],rootLocation=new int[2];
        root.getViewTreeObserver().addOnPreDrawListener(()->{
            if(letterBubble.getVisibility()!=View.VISIBLE)return true;
            if(pages.drawerProgress()<.99f){hideLetter.run();return true;}
            frame.getLocationInWindow(paneLocation);root.getLocationInWindow(rootLocation);
            float y=rail.getTop()+letterTouchY-badge*.5f;
            letterBubble.setX(Math.max(0,paneLocation[0]-rootLocation[0]-Style.dp(this,8)-badge));
            letterBubble.setY(paneLocation[1]-rootLocation[1]+Math.max(rail.getTop(),Math.min(rail.getBottom()-badge,y)));
            return true;
        });
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int n){}public void onTextChanged(CharSequence s,int a,int b,int c){drawerStateToRestore=null;filter();}public void afterTextChanged(Editable e){}});body.setFocusableInTouchMode(true);return frame;}
    private final class DrawerRow extends LinearLayout {
        final TextView letter,label;final ImageView image;final PrecomputedText.Params metrics;
        String iconKey;Drawable.ConstantState iconSource;int rowPosition=-1,rowGeneration;
        @Override protected void onMeasure(int width,int height){super.onMeasure(width,height);
            if(rowGeneration==letterMeasureGeneration&&rowPosition>=0&&rowPosition<rowHeights.length&&getMeasuredWidth()==letterRowsWidth)rowHeights[rowPosition]=getMeasuredHeight();
        }
        DrawerRow(){super(HomeActivity.this);setGravity(Gravity.CENTER_VERTICAL);setPadding(0,Style.dp(HomeActivity.this,5),0,Style.dp(HomeActivity.this,5));
            letter=Style.text(HomeActivity.this,"",12,Style.MUTED);addView(letter,new LinearLayout.LayoutParams(Style.dp(HomeActivity.this,14),-2));
            image=new ImageView(HomeActivity.this);addView(image,new LinearLayout.LayoutParams(Style.dp(HomeActivity.this,30),Style.dp(HomeActivity.this,30)));
            label=Style.text(HomeActivity.this,"",15,Style.INK);label.setShadowLayer(3,0,1,0xff000000);label.setMaxLines(2);label.setEllipsize(TextUtils.TruncateAt.END);label.setPadding(Style.dp(HomeActivity.this,8),0,Style.dp(HomeActivity.this,8),0);addView(label,new LinearLayout.LayoutParams(0,-2,1));
            metrics=label.getTextMetricsParams();
        }
    }
    private View drawerRow(int p,boolean withIcon,View recycled){
        LauncherActivityInfo app=filtered.get(p);DrawerRow row=recycled instanceof DrawerRow?(DrawerRow)recycled:new DrawerRow();
        String group=p==0||!initial(filtered.get(p-1)).equals(initial(app))?initial(app):"";
        if(!TextUtils.equals(row.letter.getText(),group))row.letter.setText(group);
        AppText details=text(app);String name=details.label;
        if(!TextUtils.equals(row.label.getText(),name))row.label.setText(details.rendered==null||!row.metrics.equals(details.rendered.getParams())?name:details.rendered);
        String key=withIcon?id(app):null;
        Drawable.ConstantState source=withIcon?icons.get(key):null;
        if(!Objects.equals(row.iconKey,key)||row.iconSource!=source){row.image.setImageDrawable(withIcon?icon(app):null);row.iconKey=key;row.iconSource=source;}
        row.setContentDescription(name);row.rowPosition=p;row.rowGeneration=letterMeasureGeneration;return row;
    }
    private void clearLetterSpacing(){
        if(list==null||!letterSpacing)return;
        int first=list.getFirstVisiblePosition(),top=list.getChildCount()==0?Style.dp(this,12):list.getChildAt(0).getTop();
        letterSpacing=false;alignLetterRow(first,top,Style.dp(this,12),Style.dp(this,8));
    }
    private void alignLetterRow(int position,int top,int padTop,int padBottom){
        pendingGeneration=++letterJumpGeneration;
        pendingPosition=position;
        pendingOffset=top-padTop;
        if(list.getPaddingTop()==padTop&&list.getPaddingBottom()==padBottom){if(!paddingLayoutPending)list.setSelectionFromTop(position,pendingOffset);return;}
        // ListView refreshes its internal list-padding cache during measurement.
        // Select after that layout so the previous padding cannot shift the row.
        if(!paddingLayoutPending){paddingLayoutPending=true;list.getViewTreeObserver().addOnGlobalLayoutListener(applyLetterSelection);}
        list.setPadding(0,padTop,0,padBottom);list.requestLayout();
    }
    private void invalidateLetterRows(){
        ++letterMeasureGeneration;rowHeights=new int[filtered.size()];
    }
    private void measureLetterRows(){
        int width=list.getWidth();if(width<=0)return;
        if(letterRowsWidth!=width||rowHeights.length!=filtered.size()){
            letterRowsWidth=width;invalidateLetterRows();
        }
    }
    private int rowHeight(int position){
        if(rowHeights[position]>0)return rowHeights[position];
        if(measureRow==null)measureRow=new DrawerRow();
        View row=drawerRow(position,false,measureRow);
        row.measure(View.MeasureSpec.makeMeasureSpec(letterRowsWidth,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        return rowHeights[position]=row.getMeasuredHeight();
    }
    private int scrubLetter(int slot,float coordinate,float localY,boolean tap){
        main.removeCallbacks(hideLetter);
        if(search.hasFocus())hideKeyboard();
        int last=filtered.size()-1;
        int active=slot;
        if(last>=0 && list.getWidth()>0 && list.getHeight()>0){
            if(tap){
                int row=Math.min(last,sectionStart[slot]);
                int height=rowHeight(row);
                float finger=rail.getTop()+localY;
                positionRailRow(row,Math.round(alignedTop(height,finger)),height,true);
            }else{
                // Index 0 and the final index are rail edges; the other knots are glyph centers.
                float knot=coordinate<0?2*coordinate+1:coordinate+1;
                int lastSlot=AlphabetRail.LETTERS.length()-1;
                if(coordinate>lastSlot)knot=lastSlot+1+2*(coordinate-lastSlot);
                knot=Math.max(0,Math.min(dragRows.length-1,knot));
                int lower=Math.min((int)knot,dragRows.length-2);
                float target=dragRows[lower]+(knot-lower)*(dragRows[lower+1]-dragRows[lower]);
                int row=(int)target;
                float progress=target-row;
                int height=cachedHeight(row,minimumRowHeight());
                positionRailRow(row,-Math.min(height-1,Math.round(progress*height)),height,false);
                if(rowHeights[row]==0){
                    refineGeneration=letterJumpGeneration;
                    refineRow=row;refineProgress=progress;
                }
                active=0;
                while(active<lastSlot && sectionStart[active+1]<=row)active++;
            }
        }
        letterTouchY=localY;
        String label=AlphabetRail.LABELS[active];
        if(!TextUtils.equals(letterBubble.getText(),label))letterBubble.setText(label);
        letterBubble.setVisibility(View.VISIBLE);
        return active;
    }
    private int minimumRowHeight(){return Style.dp(this,30)+2*Style.dp(this,5);}
    private void positionRailRow(int row,int y,int height,boolean tap){
        int minimum=minimumRowHeight();
        int padTop=tap?Math.max(Style.dp(this,12),y-row*minimum):0;
        // Keep the scrollable end inset fixed throughout a drag. Changing padding
        // on every move makes ListView defer each new selection for another layout.
        int padBottom=tap?Math.max(Style.dp(this,8),list.getHeight()-y-height-(filtered.size()-1-row)*minimum)
                         :Math.max(0,list.getHeight()-minimum);
        letterSpacing=true;
        alignLetterRow(row,y,padTop,padBottom);
    }
    private void refineScrubPosition(){
        if(refineGeneration!=letterJumpGeneration || paddingLayoutPending)return;
        View current=list.getChildAt(refineRow-list.getFirstVisiblePosition());
        if(current==null)return;
        refineGeneration=-1;
        int height=rowHeights[refineRow]=current.getHeight();
        int top=-Math.min(height-1,Math.round(refineProgress*height));
        if(current.getTop()!=top)positionRailRow(refineRow,top,height,false);
    }
    private int cachedHeight(int row,int minimum){return rowHeights[row]>0?rowHeights[row]:minimum;}
    private float alignedTop(int height,float finger){
        return Math.max(0,Math.min(list.getHeight()-height,finger-height*.5f));
    }
    private AppText text(LauncherActivityInfo a){String key=id(a);AppText value=appText.get(key);if(value==null){value=new AppText(a.getLabel().toString());appText.put(key,value);}return value;}
    private String label(LauncherActivityInfo a){return text(a).label;}
    private String initial(LauncherActivityInfo a){return text(a).initial;}
    private Set<String> hiddenApps(){return getSharedPreferences("drawer",0).getStringSet("hidden",Collections.emptySet());}
    private void hiddenAppsDialog(){
        Set<String> chosen=new HashSet<>(hiddenApps());
        new Glass.Builder(this).setTitle("Hidden apps").setView(hiddenChoices(chosen)).setPositiveButton("Save",(dialog,which)->saveHidden(chosen)).setNegativeButton("Cancel",null).show();
    }
    private void saveHidden(Set<String> chosen){
        getSharedPreferences("drawer",0).edit().putStringSet("hidden",new HashSet<>(chosen)).apply();filter();
    }
    private ListView hiddenChoices(Set<String> chosen){
        ArrayList<LauncherActivityInfo> entries=new ArrayList<>(apps);
        ListView choices=new ListView(this);
        choices.setAdapter(new BaseAdapter(){
            public int getCount(){return entries.size();}
            public Object getItem(int i){return entries.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,ViewGroup parent){
                LauncherActivityInfo app=entries.get(i);
                LinearLayout row=Style.row(HomeActivity.this);
                Style.pad(row,8);
                ImageView image=new ImageView(HomeActivity.this);
                image.setImageDrawable(icon(app));
                appImages.put(image,id(app));
                row.addView(image,new LinearLayout.LayoutParams(Style.dp(HomeActivity.this,36),Style.dp(HomeActivity.this,36)));
                CheckBox check=new CheckBox(HomeActivity.this);
                check.setText(label(app));check.setTextColor(Style.INK);
                check.setChecked(chosen.contains(id(app)));
                check.setOnCheckedChangeListener((v,on)->{if(on)chosen.add(id(app));else chosen.remove(id(app));});
                row.addView(check,new LinearLayout.LayoutParams(-1,-2));
                row.setOnClickListener(v->check.toggle());
                return row;
            }
        });
        return choices;
    }
    private void filter(){clearLetterSpacing();++letterJumpGeneration;Set<String> hidden=hiddenApps();String q=search.getText().toString().toLowerCase(Locale.getDefault());filtered.clear();for(LauncherActivityInfo a:apps)if(!hidden.contains(id(a))&&text(a).search.contains(q))filtered.add(a);int row=0;
        for(int slot=0;slot<AlphabetRail.LETTERS.length();slot++){
            sectionStart[slot]=row;
            while(row<filtered.size() && initial(filtered.get(row)).equals(AlphabetRail.LABELS[slot]))row++;
        }
        sectionStart[sectionStart.length-1]=filtered.size();
        indexDragRows();
        invalidateLetterRows();adapter.notifyDataSetChanged();}
    private void indexDragRows(){
        int last=Math.max(0,filtered.size()-1);
        int previous=0;
        dragRows[0]=0;
        for(int knot=1;knot<dragRows.length;knot++){
            boolean bottom=knot==dragRows.length-1;
            int row=bottom?last:sectionStart[knot-1];
            // Empty sections and duplicate endpoint rows cannot anchor a moving gesture.
            if(!bottom && (row==sectionStart[knot] || row==0 || row==last))continue;
            dragRows[knot]=row;
            float from=railUnits(previous),to=railUnits(knot);
            for(int gap=previous+1;gap<knot;gap++){
                float fraction=(railUnits(gap)-from)/(to-from);
                dragRows[gap]=dragRows[previous]+fraction*(row-dragRows[previous]);
            }
            previous=knot;
        }
    }
    private float railUnits(int knot){
        if(knot==0)return 0;
        if(knot==dragRows.length-1)return AlphabetRail.LETTERS.length();
        return knot-.5f;
    }
    private void restoreDrawerViewport(){
        Bundle state=drawerStateToRestore;
        drawerStateToRestore=null;
        if(state==null||pages.page!=2)return;
        int[] letterPadding=state.getIntArray("letterPadding");
        if(letterPadding!=null){
            letterSpacing=true;
            list.setPadding(0,letterPadding[0],0,letterPadding[1]);
        }
        // The catalog loads asynchronously. Restore after the filtered rows exist.
        list.onRestoreInstanceState(state.getParcelable("viewport"));
    }
    void reload(){
        catalogDirty=true;
        if(!started)return;
        int ticket=++generation;
        long cacheTicket=artworkEpoch=HomeArtworkCache.epoch();
        android.content.res.Configuration artworkConfiguration=new android.content.res.Configuration(getResources().getConfiguration());
        String previousSignature=catalogSignature;
        PrecomputedText.Params textParams=drawerTextParams;
        Drawable.ConstantState previousPlaceholder=placeholderIcon;
        LinkedHashSet<String> priority=new LinkedHashSet<>(store.dock);
        rasterDp.clear();for(String key:store.dock)rasterDp.put(key,IconArtwork.DOCK_DP);
        for(HomeStore.Icon icon:store.icons)priority.add(icon.component);
        HashMap<String,Drawable.ConstantState> persistedReady=new HashMap<>();
        for(String key:priority)if(icons.containsKey(key))persistedReady.put(key,icons.get(key));
        String query=search.getText().toString().toLowerCase(Locale.getDefault());
        loader.execute(()->{
            try{
                if(ticket!=generation)return;
                // A cold process has no ready pixels. Fill saved targets before discovery
                // or optional wallpaper work; their first view uses a cheap initial.
                HashMap<String,Drawable.ConstantState> earlyArtwork=new HashMap<>();
                int earlyPriority=android.os.Process.getThreadPriority(android.os.Process.myTid());
                try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);for(String key:priority){
                    if(ticket!=generation)return;
                    if(persistedReady.containsKey(key))continue;
                    ComponentName component=ComponentName.unflattenFromString(key);if(component==null)continue;
                    LauncherActivityInfo saved;
                    try{saved=launcher.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component),android.os.Process.myUserHandle());}catch(RuntimeException unavailable){continue;}
                    if(saved==null)continue;
                    Drawable.ConstantState artwork=IconArtwork.raster(this,loadIcon(saved).newDrawable(getResources()).mutate(),rasterDp.getOrDefault(key,IconArtwork.DRAWER_DP),true);
                    earlyArtwork.put(key,artwork);
                    HashMap<String,Drawable.ConstantState> one=new HashMap<>();one.put(key,artwork);publishIcons(ticket,one,new HashMap<>());
                }}finally{android.os.Process.setThreadPriority(earlyPriority);}
                ArrayList<LauncherActivityInfo> fresh=new ArrayList<>(launcher.getActivityList(null,android.os.Process.myUserHandle()));
                fresh.removeIf(app->app.getComponentName().getPackageName().equals(getPackageName()));
                HashMap<String,AppText> freshText=new HashMap<>();
                Collator collator=Collator.getInstance();
                for(LauncherActivityInfo app:fresh){
                    if(Thread.currentThread().isInterrupted()||ticket!=generation)return;
                    AppText value=new AppText(app.getLabel().toString());
                    freshText.put(id(app),value);
                }
                fresh.sort((a,b)->{
                    AppText left=freshText.get(id(a)),right=freshText.get(id(b));
                    int section=left.initial.compareTo(right.initial);
                    return section!=0?section:collator.compare(left.label,right.label);
                });
                StringBuilder signature=new StringBuilder();
                for(LauncherActivityInfo app:fresh){
                    signature.append(id(app)).append('\n')
                            .append(freshText.get(id(app)).label).append('\n')
                            .append(app.getApplicationInfo().publicSourceDir).append('\n');
                }
                String next=signature.toString();
                if(next.equals(previousSignature)){
                    runOnUiThread(()->{if(!isDestroyed()&&ticket==generation){
                        // A new Activity can reuse pixels before discovery. Validate the
                        // catalog, then publish its fresh handles without rerasterizing it.
                        if(apps.isEmpty()){apps.addAll(fresh);appText.clear();appText.putAll(freshText);filter();restoreDrawerViewport();}
                        catalogDirty=false;ensureDockArtwork();
                    }});return;
                }
                // Cold rows need a cheap placeholder too: prepare once before publishing names,
                // rather than decoding/drawing native adaptive art in each first row.
                Drawable.ConstantState readyPlaceholder=previousPlaceholder!=null?previousPlaceholder:
                        IconArtwork.raster(this,getPackageManager().getDefaultActivityIcon(),IconArtwork.DRAWER_DP,true);
                int firstRows=0;
                for(LauncherActivityInfo app:fresh)if(freshText.get(id(app)).search.contains(query)&&firstRows++<16)priority.add(id(app));
                Runnable assets=()->{
                    HashMap<String,Drawable.ConstantState> batch=new HashMap<>();
                    HashMap<String,Drawable.ConstantState> allReady=new HashMap<>();
                    HashMap<String,AppText> textBatch=new HashMap<>();
                    ArrayList<LauncherActivityInfo> ordered=new ArrayList<>();
                    for(LauncherActivityInfo app:fresh)if(priority.contains(id(app)))ordered.add(app);
                    for(LauncherActivityInfo app:fresh)if(!priority.contains(id(app)))ordered.add(app);
                    int previousPriority=android.os.Process.getThreadPriority(android.os.Process.myTid());
                    HomeArtworkCache.Snapshot ready;
                    try{
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        for(LauncherActivityInfo app:ordered){
                            if(Thread.currentThread().isInterrupted()||ticket!=generation)return;
                            // Published AppText objects are immutable after delivery. Prepare a new
                            // value for the remaining labels, alongside their off-thread artwork.
                            AppText value=new AppText(freshText.get(id(app)).label);
                            value.rendered=PrecomputedText.create(value.label,textParams);textBatch.put(id(app),value);
                            String key=id(app);
                            Drawable.ConstantState artwork=earlyArtwork.get(key);
                            if(artwork==null)artwork=IconArtwork.raster(this,loadIcon(app).newDrawable(getResources()).mutate(),rasterDp.getOrDefault(key,IconArtwork.DRAWER_DP),priority.contains(key));
                            batch.put(key,artwork);allReady.put(key,artwork);
                            if(batch.size()==8){publishIcons(ticket,new HashMap<>(batch),new HashMap<>(textBatch));batch.clear();textBatch.clear();}
                        }
                        if(!batch.isEmpty())publishIcons(ticket,batch,textBatch);
                        HashMap<String,String> labels=new HashMap<>();for(Map.Entry<String,AppText> entry:freshText.entrySet())labels.put(entry.getKey(),entry.getValue().label);
                        ready=new HomeArtworkCache.Snapshot(artworkConfiguration,next,labels,allReady);
                    }finally{android.os.Process.setThreadPriority(previousPriority);}
                    runOnUiThread(()->{if(!isDestroyed()&&ticket==generation){catalogSignature=next;catalogDirty=false;HomeArtworkCache.publish(cacheTicket,ready);ensureDockArtwork();}});
                };
                runOnUiThread(()->{
                    if(isDestroyed()||ticket!=generation)return;
                    // An incomplete snapshot must reload after a lifecycle cancellation.
                    catalogSignature="";
                    placeholderIcon=readyPlaceholder;
                    apps.clear();apps.addAll(fresh);appText.clear();appText.putAll(freshText);
                    // Keep already-ready dock/home artwork while replacements load. Removed
                    // components disappear now; new rows can show their names immediately.
                    icons.keySet().retainAll(freshText.keySet());
                    filter();restoreDrawerViewport();renderDock();homeGrid.refreshIcons();widgetGrid.refreshIcons();
                    // Let the named catalog submit its first frame before font and artwork
                    // preparation competes for native caches/rendering resources. Never hold
                    // the serial loader waiting for UI; a hidden surface has a bounded fallback.
                    Runnable startAssets=new Runnable(){
                        boolean queued;
                        public void run(){
                            if(queued)return;queued=true;main.removeCallbacks(this);
                            if(!isDestroyed()&&ticket==generation)loader.execute(()->{
                                try{assets.run();}catch(Exception e){android.util.Log.e("ButlerHome","App artwork",e);}
                            });
                        }
                    };
                    if(root.isHardwareAccelerated())root.getViewTreeObserver().registerFrameCommitCallback(()->main.post(startAssets));
                    main.postDelayed(startAssets,250);
                    root.invalidate();
                });
            }catch(Exception e){android.util.Log.e("ButlerHome","App discovery",e);}
        });
    }
    private void publishIcons(int ticket,HashMap<String,Drawable.ConstantState> ready,HashMap<String,AppText> readyText){
        runOnUiThread(()->{
            if(isDestroyed()||ticket!=generation)return;
            icons.putAll(ready);appText.putAll(readyText);
            for(Map.Entry<ImageView,String> entry:appImages.entrySet()){
                Drawable.ConstantState state=ready.get(entry.getValue());
                if(state!=null)entry.getKey().setImageDrawable(state.newDrawable(getResources()).mutate());
            }
            // Update only affected visible artwork, without relaying out or filtering the list.
            for(int i=0;i<list.getChildCount();i++)if(list.getChildAt(i) instanceof DrawerRow){
                DrawerRow row=(DrawerRow)list.getChildAt(i);Drawable.ConstantState state=ready.get(row.iconKey);
                if(state!=null){row.image.setImageDrawable(state.newDrawable(getResources()).mutate());row.iconSource=state;}
            }
        });
    }
    private String id(LauncherActivityInfo a){return componentIds.computeIfAbsent(a.getComponentName(),ComponentName::flattenToString);}
    private LauncherActivityInfo app(String key){for(LauncherActivityInfo a:apps)if(id(a).equals(key))return a;
        // Persisted icons resolve before asynchronous app discovery on recreation.
        ComponentName component=ComponentName.unflattenFromString(key);if(component==null)return null;
        try{return launcher.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component),android.os.Process.myUserHandle());}catch(RuntimeException unavailable){return null;}}
    private Drawable.ConstantState loadIcon(LauncherActivityInfo app){
        Drawable icon;
        try{icon=app.getBadgedIcon(getResources().getDisplayMetrics().densityDpi);}catch(RuntimeException unavailable){icon=getPackageManager().getDefaultActivityIcon();}
        Drawable.ConstantState state=icon.getConstantState();
        if(state!=null)return state;
        int size=Style.dp(this,72);Bitmap bitmap=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888);
        icon.setBounds(0,0,size,size);icon.draw(new Canvas(bitmap));return new BitmapDrawable(getResources(),bitmap).getConstantState();
    }
    private Drawable icon(LauncherActivityInfo app){
        String key=id(app);Drawable.ConstantState state=icons.get(key);
        if(state==null)return new PendingIcon(this,label(app));
        return state.newDrawable(getResources()).mutate();
    }
    private Drawable defaultIcon(){
        if(placeholderIcon==null)return new PendingIcon(this,"?");
        return placeholderIcon.newDrawable(getResources()).mutate();
    }
    private void ensureDockArtwork(){
        for(String key:store.dock){LauncherActivityInfo app=app(key);if(app!=null)ensureDockArtwork(app);}
    }
    private void ensureDockArtwork(LauncherActivityInfo app){
        String key=id(app);rasterDp.put(key,IconArtwork.DOCK_DP);
        // The running catalog reads this request before rasterizing each app. Its
        // completion checks again, covering a dock edit after that app was prepared.
        if(catalogDirty||!started)return;
        Drawable.ConstantState state=icons.get(key);if(state==null)return;
        if(IconArtwork.sizeDp(state)>=IconArtwork.DOCK_DP)return;
        int ticket=generation;if(Objects.equals(dockRasterQueued.get(key),ticket))return;
        dockRasterQueued.put(key,ticket);
        loader.execute(()->{
            Drawable.ConstantState upgraded=null;
            int previousPriority=android.os.Process.getThreadPriority(android.os.Process.myTid());
            try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);if(ticket==generation)upgraded=IconArtwork.raster(this,loadIcon(app).newDrawable(getResources()).mutate(),IconArtwork.DOCK_DP,true);}
            catch(RuntimeException unavailable){android.util.Log.w("ButlerHome","Dock artwork",unavailable);}
            finally{android.os.Process.setThreadPriority(previousPriority);}
            Drawable.ConstantState result=upgraded;
            runOnUiThread(()->{
                if(Objects.equals(dockRasterQueued.get(key),ticket))dockRasterQueued.remove(key);
                if(result!=null&&!isDestroyed()&&ticket==generation&&store.dock.contains(key)){
                    HashMap<String,Drawable.ConstantState> batch=new HashMap<>();batch.put(key,result);publishIcons(ticket,batch,new HashMap<>());
                    if(!catalogDirty)HomeArtworkCache.update(getResources(),artworkEpoch,key,result);
                }
            });
        });
    }
    private void launch(LauncherActivityInfo a){if(a==null){Style.toast(this,"This app is unavailable");return;}try{setEditing(false);launcher.startMainActivity(a.getComponentName(),a.getUser(),null,null);}catch(Exception e){Style.toast(this,"This app is unavailable");reload();}}
    View iconTile(HomeStore.Icon item){LauncherActivityInfo app=app(item.component);FrameLayout tile=new FrameLayout(this);LinearLayout center=Style.col(this);center.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);center.setPadding(0,Style.dp(this,12),0,0);ImageView image=new ImageView(this);image.setImageDrawable(app==null?defaultIcon():icon(app));if(app!=null)appImages.put(image,id(app));center.addView(image,new LinearLayout.LayoutParams(Style.dp(this,27),Style.dp(this,27)));TextView label=Style.text(this,app==null?"Unavailable":label(app),12,Style.INK);label.setShadowLayer(4,0,1,0xff000000);label.setGravity(Gravity.CENTER);label.setMaxLines(2);center.addView(label,new LinearLayout.LayoutParams(-1,-2));tile.addView(center,new FrameLayout.LayoutParams(-1,-1));tile.setContentDescription(app==null?"Unavailable app":label(app));tile.setOnClickListener(v->{if(editing)iconMenu(item);else launch(app);});tile.setOnLongClickListener(v->{beginMove(v,item);return true;});if(editing){TextView remove=Style.button(this,"−","Remove app from home",()->{store.icons.remove(item);store.save();renderLayout();});remove.setTextSize(22);FrameLayout.LayoutParams at=new FrameLayout.LayoutParams(Style.dp(this,32),Style.dp(this,32),Gravity.TOP|Gravity.LEFT);tile.addView(remove,at);}return tile;}
    private boolean beginAppDrag(View source,DragItem item){
        editingBeforeAppDrag=editing;
        dropTargets.show(item);
        if(!source.startDragAndDrop(ClipData.newPlainText("App",item.component),new View.DragShadowBuilder(source),item,0)){
            dropTargets.finish();
            return true;
        }
        editing=true;
        if(item.placement==null)pages.show(1,false);
        main.post(this::renderLayout);
        return true;
    }
    void dropApp(DragItem item,boolean uninstall){
        LauncherActivityInfo target=app(item.component);
        if(target==null){Style.toast(this,"This app is unavailable");return;}
        if(uninstall){
            Intent request=new Intent(Intent.ACTION_DELETE,android.net.Uri.fromParts("package",target.getComponentName().getPackageName(),null));
            request.putExtra(Intent.EXTRA_RETURN_RESULT,true);
            uninstallPackage=target.getComponentName().getPackageName();
            try{startActivityForResult(request,REQUEST_UNINSTALL);}
            catch(ActivityNotFoundException|SecurityException e){uninstallPackage=null;Style.toast(this,"Android couldn’t open the uninstaller");}
        }else{
            Set<String> hidden=new HashSet<>(hiddenApps());
            hidden.add(item.component);
            saveHidden(hidden);
            Style.toast(this,target.getLabel()+" hidden from the drawer");
        }
        if(item.placement==null){
            setEditing(editingBeforeAppDrag);
            pages.show(2,false);
        }
    }
    private void finishUninstall(int result){
        String name=uninstallPackage;
        uninstallPackage=null;
        if(result!=RESULT_OK||name==null)return;
        try{getPackageManager().getApplicationInfo(name,0);return;}
        catch(PackageManager.NameNotFoundException removed){
            String prefix=name+"/";
            store.icons.removeIf(icon->icon.component.startsWith(prefix));
            store.dock.removeIf(key->key.startsWith(prefix));
            store.save();
            Set<String> hidden=new HashSet<>(hiddenApps());
            if(hidden.removeIf(key->key.startsWith(prefix)))saveHidden(hidden);
            renderLayout();
            reload();
        }
    }
    void beginMove(View v,HomeStore.Placement item){
        if(item instanceof HomeStore.Icon&&app(((HomeStore.Icon)item).component)!=null){
            beginAppDrag(v,new DragItem(((HomeStore.Icon)item).component,item));
            return;
        }
        boolean wasEditing=editing;if(!wasEditing){editing=true;syncEditBar();}boolean drag=v.startDragAndDrop(ClipData.newPlainText("Move",item.key),new View.DragShadowBuilder(v),new DragItem(null,item),0);if(!drag||!wasEditing)main.postDelayed(this::renderLayout,80);
    }
    private void iconMenu(HomeStore.Icon icon){new Glass.Builder(this).setTitle("Home app").setItems(new String[]{"Add to dock","Remove from home"},(d,n)->{if(n==0){if(!store.dock.contains(icon.component))store.dock.add(icon.component);}else store.icons.remove(icon);store.save();renderLayout();}).show();}
    void renderDock(){
        if(dock==null)return;
        dock.removeAllViews();
        preferredDockSlotWidth=Style.dp(this,GlassDock.MIN_TAP_TARGET_DP*dockSizePercent/100f);
        dockSlotWidth=preferredDockSlotWidth;
        dockHeight=GlassDock.height(this,dockSizePercent);
        float compactIcon=Math.max(27,Math.min(34,getResources().getConfiguration().screenWidthDp*.075f));
        dockIconSize=Style.dp(this,compactIcon*dockSizePercent/100f);
        int padding=Style.dp(this,5*dockSizePercent/100f);
        dock.setPadding(padding,0,padding,0);
        for(String key:store.dock){
            LauncherActivityInfo app=app(key);
            if(app==null)continue;
            LinearLayout item=Style.col(this);
            item.setGravity(Gravity.CENTER);
            ImageView image=new ImageView(this);
            image.setImageDrawable(icon(app));
            ensureDockArtwork(app);
            appImages.put(image,id(app));
            item.addView(image,new LinearLayout.LayoutParams(dockIconSize,dockIconSize));
            item.setContentDescription("Open "+label(app));
            dock.addView(item,new LinearLayout.LayoutParams(dockSlotWidth,-1));
            item.setOnClickListener(v->{if(editing)dockMenu(key,label(app));else launch(app);});
            item.setOnLongClickListener(v->{setEditing(true);dockMenu(key,label(app));return true;});
        }
        if(editing){
            TextView add=Style.button(this,"+","Choose dock apps",this::chooseDock);
            dock.addView(add,new LinearLayout.LayoutParams(dockSlotWidth,-1));
        }
        dockHasContent=dock.getChildCount()>0;
        pages.homeBottom(dockHasContent?Style.dp(this,dockHeight+16):0);
        positionDock();
    }
    private void positionDock(){
        if(glassDock==null)return;
        int count=dock.getChildCount();
        int available=Math.max(0,pages.getWidth()-Style.dp(this,2*GlassDock.SIDE_MARGIN_DP));
        int padding=dock.getPaddingLeft()+dock.getPaddingRight();
        int width=0;
        if(count>0&&available>0){
            // Keep five apps visible when their artwork and touch targets fit.
            int minSlot=Math.max(Style.dp(this,GlassDock.MIN_TAP_TARGET_DP),dockIconSize+Style.dp(this,4));
            int slot=Math.min(preferredDockSlotWidth,Math.max(minSlot,(available-padding)/Math.min(5,count)));
            if(slot!=dockSlotWidth){
                dockSlotWidth=slot;
                for(int i=0;i<count;i++){
                    View child=dock.getChildAt(i);
                    ViewGroup.LayoutParams params=child.getLayoutParams();
                    params.width=slot;
                    child.setLayoutParams(params);
                }
            }
            width=Math.min(available,count*slot+padding);
        }
        glassDock.position(started&&dockHasContent&&width>0,width,dockHeight);
    }
    private void dockMenu(String key,String label){new Glass.Builder(this).setTitle(label).setItems(new String[]{"Move left","Move right","Remove from dock"},(d,n)->{int i=store.dock.indexOf(key);if(i<0)return;if(n==2)store.dock.remove(i);else{int j=i+(n==0?-1:1);if(j>=0&&j<store.dock.size())Collections.swap(store.dock,i,j);}store.save();renderLayout();}).show();}
    private void chooseDock(){ArrayList<LauncherActivityInfo> snapshot=new ArrayList<>(apps);String[] names=new String[snapshot.size()];boolean[] chosen=new boolean[snapshot.size()];LinkedHashSet<String> selected=new LinkedHashSet<>(store.dock);for(int i=0;i<snapshot.size();i++){names[i]=label(snapshot.get(i));chosen[i]=selected.contains(id(snapshot.get(i)));}new Glass.Builder(this).setTitle("Your dock").setMultiChoiceItems(names,chosen,(d,n,on)->{String key=id(snapshot.get(n));if(on)selected.add(key);else selected.remove(key);}).setPositiveButton("Save",(d,n)->{store.dock.clear();store.dock.addAll(selected);store.save();renderLayout();}).setNegativeButton("Cancel",null).show();}
    private void settings(){
        String[] names={"Glass appearance","Use as home","Choose another launcher",
            rotation.configured()?"Wallpaper rotation":"Set up glass wallpaper","Hidden apps","Dock size","Weather location"};
        if (!Companion.ENABLED) names = Arrays.copyOf(names, names.length - 1);
        new Glass.Builder(this).setTitle("Butler Home").setItems(names,(d,n)->{
            switch(n){
                case 0: appearance(); break;
                case 1: requestHome(); break;
                case 2:
                    try{startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));}
                    catch(ActivityNotFoundException e){Style.toast(this,"This setting isn't available");}
                    break;
                case 3: rotationSettings(); break;
                case 4: hiddenAppsDialog(); break;
                case 6: weatherLocation.settings(); break;
                case 5: chooseDockSize(); break;
            }
        }).show();
    }
    private void chooseDockSize(){
        String[] labels=new String[DOCK_SIZES.length];
        for(int i=0;i<labels.length;i++)labels[i]=DOCK_SIZES[i]+"%";
        labels[0]+=" (compact)";
        labels[Arrays.binarySearch(DOCK_SIZES,GlassDock.DEFAULT_SIZE_PERCENT)]+=" (default)";
        new Glass.Builder(this).setTitle("Dock size")
            .setSingleChoiceItems(labels,Arrays.binarySearch(DOCK_SIZES,dockSizePercent),(dialog,choice)->{
                dockSizePercent=DOCK_SIZES[choice];
                store.prefs.edit().putInt(DOCK_SIZE_PREF,dockSizePercent).apply();
                renderDock();
                dialog.dismiss();
            }).setNegativeButton("Cancel",null).show();
    }
    private int[] wallpaperSize(){Rect bounds=getWindowManager().getCurrentWindowMetrics().getBounds();return new int[]{bounds.width(),bounds.height()};}
    private WallpaperRotation.Frame currentWallpaper;
    private LensImage fadeSource;
    private WallpaperRotation.Frame pendingWallpaper;

    // Only data crosses a configuration relaunch. Views and animators belong to their window.
    private static final class RetainedHome {
        final ArrayList<LauncherActivityInfo> apps;
        final String signature;
        final HashMap<String,AppText> text;
        final HashMap<String,Drawable.ConstantState> icons;
        final android.content.res.Configuration configuration;
        final long artworkEpoch;
        final WallpaperRotation.Frame wallpaper;
        final LensImage previous;
        final long playTime;
        RetainedHome(HomeActivity home){
            apps=new ArrayList<>(home.apps);text=new HashMap<>(home.appText);icons=new HashMap<>(home.icons);
            configuration=new android.content.res.Configuration(home.getResources().getConfiguration());
            artworkEpoch=home.catalogDirty?-1:home.artworkEpoch;
            signature=home.catalogSignature;
            wallpaper=home.currentWallpaper;
            previous=home.fadeSource;
            playTime=home.wallpaperFade==null?0:home.wallpaperFade.getCurrentPlayTime();
        }
    }
    @Override public Object onRetainNonConfigurationInstance(){return new RetainedHome(this);}
    @Override public void onConfigurationChanged(android.content.res.Configuration configuration){
        super.onConfigurationChanged(configuration);
        // assetsPaths is handled in place so a wallpaper palette change keeps its window.
        // Resource-backed labels/icons must still be rediscovered for that configuration.
        placeholderIcon=null;measureRow=new DrawerRow();drawerTextParams=measureRow.metrics;
        invalidateLetterRows();catalogSignature="";reload();
    }
    private android.animation.ValueAnimator wallpaperFade;
    static final long WALLPAPER_FADE_MS=1500;
    private void armWallpaperGate(){
        main.removeCallbacks(settleWallpaper);
        if(resumed&&drewSinceResume&&hasWindowFocus()&&!touching)
            main.postDelayed(settleWallpaper,HOME_IDLE_MS);
    }
    private void closeWallpaperGate(){
        wallpaperReady=false;
        WallpaperRotation.protectTransition(true);
        main.removeCallbacks(settleWallpaper);
        if(wallpaperFade!=null)wallpaperFade.pause();
    }
    private void openWallpaperGate(){
        if(!started||!resumed||!hasWindowFocus()||!drewSinceResume||touching)return;
        wallpaperReady=true;
        WallpaperRotation.protectTransition(false);
        if(!jobScheduleChecked){
            WallpaperRotation.schedule(this);
            jobScheduleChecked=true;
        }
        if(wallpaperFade!=null)wallpaperFade.resume();
        displayPendingWallpaper();
        if(rotationRequested)refreshRotation();
    }
    private void requestRotation(){
        rotationRequested=true;
        if(wallpaperReady)refreshRotation();
    }
    void refreshRotation(){
        if(!wallpaperReady||refreshInFlight)return;
        main.removeCallbacks(rotationTick);
        rotationRequested=false;
        refreshInFlight=true;
        int[] size=wallpaperSize();
        rotation.refresh(size[0],size[1],()->wallpaperReady,result->{
            refreshInFlight=false;
            applyRotation(result);
            if(rotationRequested&&wallpaperReady)refreshRotation();
        });
    }
    private void applyRotation(WallpaperRotation.Result result){
        if(result.frame!=null&&!wallpaperFrame.equals(result.frame.generation)){
            pendingWallpaper=result.frame;
            displayPendingWallpaper();
        }
        main.removeCallbacks(rotationTick);
        if(started&&rotation.enabled())main.postDelayed(rotationTick,rotation.nextDelay());
    }
    private void displayPendingWallpaper(){
        if(!wallpaperReady||wallpaperFade!=null||pendingWallpaper==null)return;
        WallpaperRotation.Frame next=pendingWallpaper;
        pendingWallpaper=null;
        showWallpaper(next,currentWallpaper==null?null:currentWallpaper.lens,0);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(highRefresh!=null)highRefresh.motion(1000);
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                touching=true;
                closeWallpaperGate();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touching=false;
                armWallpaperGate();
                break;
        }
        return super.dispatchTouchEvent(event);
    }

    private void showWallpaper(WallpaperRotation.Frame frame,LensImage previous,long playTime){
        currentWallpaper=frame;
        wallpaperFrame=frame.generation;
        WallpaperScene scene=new WallpaperScene(frame.lens.sharp,frame.width,frame.height);
        root.setBackground(scene);
        glass.preparedBackdrop(frame.lens,frame.width,frame.height);
        if(previous!=null&&android.animation.ValueAnimator.areAnimatorsEnabled()){
            fadeSource=previous;scene.previous=previous.sharp;scene.setAlpha(0);glass.fadeFrom(previous,0);
            wallpaperFade=android.animation.ValueAnimator.ofFloat(0,1);
            wallpaperFade.setDuration(WALLPAPER_FADE_MS);
            if(highRefresh!=null)highRefresh.motion(WALLPAPER_FADE_MS+350);
            wallpaperFade.addUpdateListener(anim->{
                if(highRefresh!=null)highRefresh.motion(350);
                float progress=(float)anim.getAnimatedValue();
                scene.setAlpha(Math.round(progress*255));glass.fadeFrom(previous,progress);
            });
            wallpaperFade.addListener(new android.animation.AnimatorListenerAdapter(){
                public void onAnimationEnd(android.animation.Animator anim){
                    scene.previous=null;scene.setAlpha(255);glass.fadeFrom(null,1);wallpaperFade=null;fadeSource=null;
                    displayPendingWallpaper();
                }
            });
            wallpaperFade.start();
            if(playTime>0)wallpaperFade.setCurrentPlayTime(playTime);
        }
        updateSystemBars(frame.colors);
    }
    void chooseWallpaperFolder(){try{startActivityForResult(rotation.folderIntent(),WallpaperRotation.REQUEST_FOLDER);}catch(ActivityNotFoundException e){Style.toast(this,"The Android folder picker is unavailable");}}
    void rotationSettings(){
        String status=rotation.configured()?(rotation.enabled()?"Rotating every 30 minutes.":"Rotation paused."):"Choose a folder once to rotate your home wallpaper every 30 minutes.";
        String error=rotation.prefs.getString("error","");
        String message=status+"\n"+(glass.hasBackdrop()?"Lens active · wallpaper image loaded.":rotation.configured()?"Lens waiting for the saved wallpaper image.":"Lens off · no wallpaper folder selected.")+"\n\nImages directly in the folder are used. Home wallpaper and glass share the same image. Lock-screen wallpaper is not targeted. Android may delay background changes; home catches up when opened."+(error.isEmpty()?"":"\n\n"+error);
        AlertDialog.Builder builder=new Glass.Builder(this).setTitle("Wallpaper rotation").setMessage(message).setPositiveButton(rotation.configured()?"Choose another folder":"Choose folder",(d,n)->chooseWallpaperFolder()).setNegativeButton("Close",null);
        if(rotation.configured())builder.setNeutralButton(rotation.enabled()?"Pause":"Resume",(d,n)->{if(rotation.enabled()){rotation.pause();main.removeCallbacks(rotationTick);}else{rotation.resume();requestRotation();}});builder.show();
    }
    void appearance(){
        if(appearanceDialog!=null)return;
        LinearLayout body=Style.col(this);body.setPadding(Style.dp(this,24),Style.dp(this,8),Style.dp(this,24),Style.dp(this,12));
        TextView description=Style.text(this,glass.hasBackdrop()?"Lens active · using your wallpaper image.":"Lens is off. Choose a wallpaper folder to enable refraction and 30-minute rotation. Until then, the dock uses a drawn translucent material.",16,Style.MUTED);body.addView(description);
        if(!glass.hasBackdrop()){body.addView(Style.button(this,"Choose wallpaper folder","Set up glass wallpaper",()->{appearanceDialog.dismiss();chooseWallpaperFolder();}));}Style.gap(body,24);
        appearanceSlider(body,"Frostiness",glass.frost(),"Clear","Frosted",glass::setFrost);
        Style.gap(body,12);
        appearanceSlider(body,"Curvature",glass.curvature(),"Flat","Strong",glass::setCurvature);
        appearanceDialog=new Glass.Builder(this).setTitle("Glass appearance").setView(body).setPositiveButton("Done",null).create();
        appearanceDialog.setOnDismissListener(d->{saveAppearance();appearanceDialog=null;});appearanceDialog.show();
    }
    private void appearanceSlider(LinearLayout body,String name,int initial,String low,String high,java.util.function.IntConsumer apply){
        TextView value=Style.title(this,name+" · "+initial+"%",18);body.addView(value);
        SeekBar slider=new SeekBar(this);slider.setMax(100);slider.setProgress(initial);slider.setContentDescription("Glass "+name.toLowerCase(Locale.ROOT));
        slider.setProgressTintList(android.content.res.ColorStateList.valueOf(Style.INK));slider.setThumbTintList(android.content.res.ColorStateList.valueOf(Style.INK));
        body.addView(slider,new LinearLayout.LayoutParams(-1,Style.dp(this,56)));
        LinearLayout ends=Style.row(this);TextView clear=Style.text(this,low,14,Style.MUTED),frosted=Style.text(this,high,14,Style.MUTED);frosted.setGravity(Gravity.RIGHT);ends.addView(clear,new LinearLayout.LayoutParams(0,-2,1));ends.addView(frosted,new LinearLayout.LayoutParams(0,-2,1));body.addView(ends);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar bar,int progress,boolean fromUser){apply.accept(progress);value.setText(name+" · "+progress+"%");bar.setStateDescription(progress+" percent");}
            public void onStartTrackingTouch(SeekBar bar){}public void onStopTrackingTouch(SeekBar bar){saveAppearance();}
        });
    }
    private void saveAppearance(){if(!glass.persist())Style.toast(this,"Couldn't save glass appearance");}
    private void refreshSystemBars(){int ticket=++wallpaperGeneration;loader.execute(()->{WallpaperColors colors;try{colors=wallpaper.getWallpaperColors(WallpaperManager.FLAG_SYSTEM);}catch(SecurityException|IllegalArgumentException e){colors=null;}final WallpaperColors result=colors;main.post(()->{if(started&&wallpaperFrame.isEmpty()&&ticket==wallpaperGeneration)updateSystemBars(result);});});}
    /** Only public color metadata; no wallpaper image access or screenshot permission. */
    void updateSystemBars(WallpaperColors colors){
        boolean light=colors!=null&&(colors.getColorHints()&WallpaperColors.HINT_SUPPORTS_DARK_TEXT)!=0;
        int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS|WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        WindowInsetsController bars=getWindow().getInsetsController();if(bars!=null)bars.setSystemBarsAppearance(light?mask:0,mask);
        // Unknown metadata gets a quiet scrim so white system glyphs remain legible.
        systemBarShade.unknown=colors==null;systemBarShade.invalidateSelf();
    }
    /** View-owned fallback also works when Android enforces transparent system bars. */
    private static final class SystemBarShade extends Drawable {
        boolean unknown=true;int top,bottom;final Paint paint=new Paint();
        public void draw(Canvas c){if(!unknown)return;paint.setColor(0x77000000);Rect b=getBounds();c.drawRect(b.left,b.top,b.right,b.top+top,paint);c.drawRect(b.left,b.bottom-bottom,b.right,b.bottom,paint);}
        public void setAlpha(int a){}public void setColorFilter(ColorFilter f){}public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    void openNotifications(){
        Intent request=new Intent(Companion.PACKAGE + ".OPEN_NOTIFICATIONS").setComponent(new ComponentName(Companion.PACKAGE,Companion.PACKAGE + ".LauncherActionReceiver"));
        request.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);request.putExtra("requestedAtElapsedMs",SystemClock.elapsedRealtime());
        try{sendOrderedBroadcast(request,null,new BroadcastReceiver(){public void onReceive(Context c,Intent i){if(getResultCode()==RESULT_OK)return;String reason=getResultData();String message="Notifications couldn't open";if("ACCESSIBILITY_UNAVAILABLE".equals(reason))message="The companion accessibility service is unavailable";else if("DEVICE_LOCKED".equals(reason))message="Unlock the phone to open notifications";else if(reason==null)message="The companion notification service is unavailable";Style.toast(HomeActivity.this,message);}},main,RESULT_CANCELED,null,null);}catch(SecurityException e){Style.toast(this,"The companion notification service is unavailable");}
    }
    private void requestHome(){RoleManager r=getSystemService(RoleManager.class);if(r.isRoleAvailable(RoleManager.ROLE_HOME)&&!r.isRoleHeld(RoleManager.ROLE_HOME))startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_HOME),50);else Style.toast(this,"Butler Home is already your home screen");}
    private void hideKeyboard(){if(search!=null){search.clearFocus();root.requestFocus();getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);}}
    void goHome(){if(search.length()>0)search.setText("");setEditing(false);pages.show(1,true);}
    private void back(){if(pages.drawerProgress()>0){hideKeyboard();pages.show(1,true);}else if(editing)setEditing(false);else goHome();}
    @Override public void onBackPressed(){back();}
    @Override protected void onNewIntent(Intent i){long diagnosticBegan=returnDiagnostics.enter("intent");super.onNewIntent(i);setIntent(i);closeWallpaperGate();armWallpaperGate();goHome();returnDiagnostics.leave("intent",diagnosticBegan);}
    @Override protected void onStart(){
        long diagnosticBegan=returnDiagnostics.enter("start");
        super.onStart();
        started=true;
        closeWallpaperGate();
        rotation.prefs.registerOnSharedPreferenceChangeListener(rotationChanged);
        if(currentWallpaper==null&&rotation.configured()){
            int[] size=wallpaperSize();
            rotation.restore(size[0],size[1],result->{
                if(started&&currentWallpaper==null&&result.frame!=null)showWallpaper(result.frame,null,0);
            });
        }
        wallpaper.addOnColorsChangedListener(wallpaperColors,main);
        if(catalogDirty)reload();
        if(currentWallpaper==null)refreshSystemBars();
        widgets.start();
        returnDiagnostics.leave("start",diagnosticBegan);
    }
    @Override protected void onResume(){
        long diagnosticBegan=returnDiagnostics.enter("resume");
        super.onResume();
        resumed=true;
        highRefresh.resume();
        ensureDockArtwork();
        drewSinceResume=false;
        touching=false;
        rotationRequested=true;
        root.invalidate();
        syncWidgetVisibility();
        glassDock.prepareReturn();
        positionDock();
        root.post(this::showGlassSetup);
        returnDiagnostics.leave("resume",diagnosticBegan);
    }
    @Override protected void onUserLeaveHint(){super.onUserLeaveHint();if(glassDock!=null)glassDock.leaving();if(returnDiagnostics!=null)returnDiagnostics.leaving();}
    @Override protected void onPause(){long diagnosticBegan=SystemClock.elapsedRealtimeNanos();resumed=false;highRefresh.pause();closeWallpaperGate();weatherLocation.leave();super.onPause();if(returnDiagnostics!=null)returnDiagnostics.leave("pause",diagnosticBegan);}
    @Override public void onWindowFocusChanged(boolean focused){long diagnosticBegan=SystemClock.elapsedRealtimeNanos();super.onWindowFocusChanged(focused);if(root!=null&&started){if(focused)armWallpaperGate();else closeWallpaperGate();}if(pages!=null)syncWidgetVisibility();if(focused&&root!=null)root.post(this::showGlassSetup);if(returnDiagnostics!=null)returnDiagnostics.focus(focused,diagnosticBegan);}
    private void showGlassSetup(){if(!started||rotation.configured()||rotation.prefs.getInt("setupShownVersion",0)>=6||!hasWindowFocus())return;
        rotation.prefs.edit().putInt("setupShownVersion",6).apply();
        new Glass.Builder(this).setTitle("Set up glass wallpaper").setMessage("Choose your wallpaper folder once. Butler will rotate its images every 30 minutes and use the same image for the glass lens. Until setup, the dock uses a translucent material without refraction.").setPositiveButton("Choose folder",(d,n)->chooseWallpaperFolder()).setNegativeButton("Not now",null).show();
    }
    @Override protected void onStop(){long diagnosticBegan=SystemClock.elapsedRealtimeNanos();if(!isChangingConfigurations()&&getSystemService(android.os.PowerManager.class).isInteractive()&&!getSystemService(android.app.KeyguardManager.class).isKeyguardLocked())glassDock.leaving();dropTargets.finish();started=false;closeWallpaperGate();WallpaperRotation.protectTransition(false);syncWidgetVisibility();main.removeCallbacks(rotationTick);rotation.prefs.unregisterOnSharedPreferenceChangeListener(rotationChanged);glassDock.hide();wallpaper.removeOnColorsChangedListener(wallpaperColors);++generation;widgets.stop();super.onStop();returnDiagnostics.leave("stop",diagnosticBegan);}
    @Override public void dump(String prefix,java.io.FileDescriptor fd,java.io.PrintWriter writer,String[] args){if(args!=null&&java.util.Arrays.asList(args).contains(HomeReturnDiagnostics.DUMP_ARGUMENT)){if(returnDiagnostics!=null)returnDiagnostics.dump(writer);return;}super.dump(prefix,fd,writer,args);}
    @Override protected void onDestroy(){HomeArtworkCache.unsubscribe(catalogChanged);if(wallpaperFade!=null)wallpaperFade.end();weatherLocation.leave();if(returnDiagnostics!=null)returnDiagnostics.destroy();loader.shutdownNow();rotation.close();glass.close();widgets.destroy();main.removeCallbacksAndMessages(null);super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle s){
        s.putInt("page",pages.page);s.putString("uninstallPackage",uninstallPackage);
        if(pages.page==2){
            Bundle drawerState=drawerStateToRestore;
            if(drawerState==null){
                drawerState=new Bundle();
                drawerState.putString("query",search.getText().toString());
                drawerState.putParcelable("viewport",list.onSaveInstanceState());
                if(letterSpacing)drawerState.putIntArray("letterPadding",new int[]{list.getPaddingTop(),list.getPaddingBottom()});
            }
            s.putBundle("drawer",drawerState);
        }
        super.onSaveInstanceState(s);
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==WidgetWeatherLocation.REQUEST_PERMISSION){
            weatherLocation.permissionResult(results);
            syncWidgetVisibility();
        }
    }
    @Override protected void onActivityResult(int q,int r,Intent d){super.onActivityResult(q,r,d);if(q==REQUEST_UNINSTALL){finishUninstall(r);return;}if(q==WallpaperRotation.REQUEST_FOLDER){if(r==RESULT_OK&&d!=null){int[] size=wallpaperSize();rotation.choose(d.getData(),d.getFlags(),size[0],size[1],result->{applyRotation(result);if(result.error!=null)Style.toast(this,result.error);else Style.toast(this,"Wallpaper rotation is on");});}return;}widgets.result(q,r,d);}
}
