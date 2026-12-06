package dev.butlerhome.launcher;

import android.app.*;
import android.animation.*;
import android.appwidget.*;
import android.content.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Platform widget host. Chrome belongs only to edit mode, never the normal tile. */
final class WidgetPanel {
    static final int HOST=61427,BIND=71,CONFIGURE=72;
    final HomeActivity activity;final HomeStore store;final AppWidgetHost host;final AppWidgetManager manager;
    private final ArrayList<StackMotion> motions=new ArrayList<>();
    private boolean listening;private AlertDialog dialog;private Runnable afterDismiss;
    WidgetPanel(HomeActivity a,HomeStore s){activity=a;store=s;manager=AppWidgetManager.getInstance(a);host=new AppWidgetHost(a,HOST);}
    void start(){try{host.startListening();listening=true;}catch(Exception e){error("Couldn't connect widgets",e);}}
    void stop(){for(StackMotion motion:new ArrayList<>(motions))motion.cancel();if(listening){host.stopListening();listening=false;}}
    void destroy(){afterDismiss=null;if(dialog!=null)dialog.dismiss();}
    void render(){activity.renderLayout();}
    private void error(String text,Exception e){Style.toast(activity,text);android.util.Log.e("ButlerHome",text,e);}
    private void show(AlertDialog next){if(dialog!=null)return;dialog=next;next.setOnDismissListener(d->{if(dialog==next)dialog=null;Runnable run=afterDismiss;afterDismiss=null;if(run!=null)activity.homeGrid.post(run);});next.show();}
    private void afterDialog(Runnable action){afterDismiss=action;}
    View tile(HomeStore.Stack stack){stack.maxHostHeightPx=0;StackTile tile=new StackTile();FrameLayout content=new WidgetViewport(activity);
        tile.addView(content,new FrameLayout.LayoutParams(-1,-1));
        if(!stack.ids.isEmpty()){stack.selected=Math.floorMod(stack.selected,stack.ids.size());AppWidgetProviderInfo selected=manager.getAppWidgetInfo(stack.ids.get(stack.selected));if(selected!=null&&Build.VERSION.SDK_INT>=31)stack.maxHostHeightPx=selected.maxResizeHeight;showWidget(content,stack,stack.ids.get(stack.selected));}
        if(activity.editing){
            LinearLayout controls=Style.row(activity);controls.setBackground(activity.glass.surface(22,LiquidGlass.CONTROL));controls.setPadding(Style.dp(activity,4),0,0,0);
            TextView title=Style.text(activity,stack.name,12,Style.INK);title.setSingleLine();title.setEllipsize(TextUtils.TruncateAt.END);title.setGravity(Gravity.CENTER_VERTICAL);title.setPadding(Style.dp(activity,6),0,Style.dp(activity,4),0);title.setContentDescription("Edit "+stack.name);title.setOnClickListener(v->edit(stack));title.setOnLongClickListener(v->{activity.beginMove(tile,stack);return true;});
            controls.addView(title,new LinearLayout.LayoutParams(-2,-1));
            TextView move=Style.button(activity,"⠿","Hold and drag "+stack.name+" to move",()->{});move.setTextSize(20);move.setBackground(null);move.setTooltipText("Hold and drag to move");move.setOnLongClickListener(v->{activity.beginMove(tile,stack);return true;});controls.addView(move,new LinearLayout.LayoutParams(Style.dp(activity,44),-1));
            tile.title=title;tile.move=move;
            TextView menu=Style.button(activity,"⋯","Widget options for "+stack.name,()->edit(stack));menu.setBackground(null);menu.setTextSize(22);controls.addView(menu,new LinearLayout.LayoutParams(Style.dp(activity,44),-1));
            FrameLayout.LayoutParams at=new FrameLayout.LayoutParams(-2,Style.dp(activity,44),Gravity.TOP|Gravity.LEFT);at.setMargins(Style.dp(activity,4),Style.dp(activity,4),Style.dp(activity,4),0);tile.addView(controls,at);tile.setOnLongClickListener(v->{activity.beginMove(tile,stack);return true;});
        }
        return tile;}
    /** Controls fit the placed rectangle; provider content always fills the same box. */
    final class StackTile extends FrameLayout {
        TextView title;View move;
        StackTile(){super(activity);}
        @Override protected void onMeasure(int width,int height){
            if(title!=null){int available=Math.max(0,MeasureSpec.getSize(width)-Style.dp(activity,8));boolean handle=available>=Style.dp(activity,160);move.setVisibility(handle?View.VISIBLE:View.GONE);title.setMaxWidth(Math.max(0,Math.min(Style.dp(activity,136),available-Style.dp(activity,handle?92:48))));}
            super.onMeasure(width,height);
        }
    }
    private void showWidget(FrameLayout container,HomeStore.Stack stack,int id){container.removeAllViews();container.addView(widgetView(container,stack,id),new FrameLayout.LayoutParams(-1,-1));}
    private View widgetView(FrameLayout container,HomeStore.Stack stack,int id){AppWidgetProviderInfo info=manager.getAppWidgetInfo(id);
        if(info==null){TextView unavailable=Style.text(activity,"Widget unavailable",14,Style.MUTED);unavailable.setGravity(Gravity.CENTER);unavailable.setOnLongClickListener(v->{activity.setEditing(true);return true;});return unavailable;}
        try{AppWidgetHostView hosted=host.createView(activity,id,info);hosted.setPadding(0,0,0,0);StackTouch touch=new StackTouch(activity,stack,container);touch.addView(hosted,new FrameLayout.LayoutParams(-1,-1));hosted.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){int lastW=-1,lastH=-1;
            public void onLayoutChange(View x,int l,int t,int r,int b,int ol,int ot,int or,int ob){int w=Math.round((r-l)/activity.getResources().getDisplayMetrics().density),h=Math.round((b-t)/activity.getResources().getDisplayMetrics().density);if(w>0&&h>0&&(w!=lastW||h!=lastH)){lastW=w;lastH=h;// This host removes framework padding. Report its actual content box.
                Bundle sizes=new Bundle();
                sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH,w);sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH,w);
                sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,h);sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,h);
                if(android.os.Build.VERSION.SDK_INT>=31){
                    ArrayList<android.util.SizeF> boxes=new ArrayList<>();boxes.add(new android.util.SizeF(w,h));
                    sizes.putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,boxes);
                }
                manager.updateAppWidgetOptions(id,sizes);}}});return touch;
        }catch(Exception e){error("Couldn't display this widget",e);return new View(activity);}}
    /** Finger-driven native layers. Selection is committed only after a successful settle. */
    final class StackMotion {
        final HomeStore.Stack stack;final WidgetViewport viewport;final View outgoing;
        View incoming;int direction,target;float progress;ValueAnimator animation;boolean finished;
        StackMotion(HomeStore.Stack s,WidgetViewport v){stack=s;viewport=v;outgoing=v.getChildAt(0);v.motion=this;v.setTag("stack-drag");motions.add(this);}
        void drag(float dy){
            int next=dy<0?1:-1;
            if(incoming==null||next!=direction){if(incoming!=null)viewport.removeView(incoming);direction=next;target=Math.floorMod(stack.selected+direction,stack.ids.size());incoming=widgetView(viewport,stack,stack.ids.get(target));viewport.addView(incoming,new FrameLayout.LayoutParams(-1,-1));}
            frame(Math.min(1,Math.abs(dy)/Math.max(1,viewport.getHeight())));
        }
        void frame(float value){progress=value;float h=viewport.getHeight();
            if(!ValueAnimator.areAnimatorsEnabled()){incoming.setVisibility(View.INVISIBLE);return;}
            incoming.setVisibility(View.VISIBLE);
            for(View v:new View[]{outgoing,incoming}){v.setCameraDistance(Style.dp(activity,1600));v.setPivotX(viewport.getWidth()/2f);v.setPivotY(h/2);}
            outgoing.setTranslationY(-direction*h*.62f*value);outgoing.setScaleX(1-.12f*value);outgoing.setScaleY(1-.12f*value);outgoing.setRotationX(direction*12*value);
            incoming.setTranslationY(direction*h*(1-value));incoming.setScaleX(.9f+.1f*value);incoming.setScaleY(.9f+.1f*value);incoming.setRotationX(-direction*12*(1-value));
            // The arriving card occludes the receding card; provider contents are never flattened.
            viewport.bringChildToFront(incoming);
        }
        void settle(float velocity,boolean canceled){
            if(finished)return;boolean commit=!canceled&&(progress>=.28f||progress>=.06f&&-direction*velocity>Style.dp(activity,650))&&progress*viewport.getHeight()-direction*velocity*.12f>0;
            if(incoming==null){finish(false);return;}
            if(!ValueAnimator.areAnimatorsEnabled()){finish(commit);return;}
            float end=commit?1:0;float distance=Math.abs(end-progress)*viewport.getHeight();long duration=Math.round(Math.max(100,Math.min(320,distance/Math.max(Style.dp(activity,800),Math.abs(velocity))*1000)));
            viewport.setTag("stack-settle");animation=ValueAnimator.ofFloat(progress,end);viewport.animation=animation;animation.setDuration(duration);animation.setInterpolator(new android.view.animation.PathInterpolator(.18f,.82f,.22f,1));
            animation.addUpdateListener(a->frame((float)a.getAnimatedValue()));animation.addListener(new AnimatorListenerAdapter(){@Override public void onAnimationEnd(Animator a){if(!finished)finish(commit);}});animation.start();
        }
        void reset(View v){v.setTranslationY(0);v.setScaleX(1);v.setScaleY(1);v.setRotationX(0);v.setAlpha(1);v.setVisibility(View.VISIBLE);}
        void finish(boolean commit){if(finished)return;finished=true;
            if(commit&&incoming!=null){stack.selected=target;store.save();viewport.removeView(outgoing);reset(incoming);}else{if(incoming!=null)viewport.removeView(incoming);reset(outgoing);}
            viewport.motion=null;viewport.animation=null;viewport.setTag(null);motions.remove(this);
            if(commit){activity.syncSelectedWidget(stack);}
            if(commit&&stack.autoSize){if(!WidgetSizing.fitSelected(activity,stack))Style.toast(activity,"No room for this widget’s default size. Move the stack or choose dimensions.");viewport.post(()->render());}
        }
        void cancel(){if(finished)return;ValueAnimator running=animation;finish(false);if(running!=null)running.cancel();}
    }
    final class WidgetViewport extends FrameLayout {
        ValueAnimator animation;StackMotion motion;
        WidgetViewport(android.content.Context c){super(c);setClipChildren(true);setClipToPadding(true);}
        @Override public boolean onInterceptTouchEvent(MotionEvent e){return animation!=null||super.onInterceptTouchEvent(e);}
        @Override public boolean onTouchEvent(MotionEvent e){return animation!=null||super.onTouchEvent(e);}
        @Override protected void onDetachedFromWindow(){if(motion!=null)motion.cancel();super.onDetachedFromWindow();}
    }
    private boolean scrollable(View v,int direction,boolean horizontal){if(horizontal?v.canScrollHorizontally(direction):v.canScrollVertically(direction))return true;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=0;i<g.getChildCount();i++)if(scrollable(g.getChildAt(i),direction,horizontal))return true;}return false;}
    /** A provider scroll wins for the whole gesture, including when it reaches its edge. */
    final class StackTouch extends FrameLayout {
        final HomeStore.Stack stack;final WidgetViewport content;float downX,downY;boolean cycling,moved,providerScroll,multiple;VelocityTracker velocity;
        final Handler handler=new Handler(Looper.getMainLooper());final Runnable hold;
        StackTouch(HomeActivity a,HomeStore.Stack s,FrameLayout c){super(a);stack=s;content=(WidgetViewport)c;hold=()->{if(!moved&&!multiple){if(activity.editing)activity.beginMove(this,stack);else activity.setEditing(true);}};setLongClickable(true);}
        void start(MotionEvent e){downX=e.getRawX();downY=e.getRawY();cycling=moved=providerScroll=multiple=false;if(velocity!=null)velocity.recycle();velocity=VelocityTracker.obtain();track(e);handler.removeCallbacks(hold);handler.postDelayed(hold,ViewConfiguration.getLongPressTimeout());}
        void track(MotionEvent e){if(velocity==null)return;MotionEvent raw=MotionEvent.obtain(e);raw.offsetLocation(e.getRawX()-e.getX(),e.getRawY()-e.getY());velocity.addMovement(raw);raw.recycle();}
        @Override public boolean onInterceptTouchEvent(MotionEvent e){int action=e.getActionMasked();if(action==MotionEvent.ACTION_DOWN){start(e);return activity.editing;}
            if(action==MotionEvent.ACTION_POINTER_DOWN){multiple=true;handler.removeCallbacks(hold);return false;}
            if(action==MotionEvent.ACTION_MOVE){float dx=e.getRawX()-downX,dy=e.getRawY()-downY;int slop=ViewConfiguration.get(activity).getScaledTouchSlop();if(Math.abs(dx)>slop||Math.abs(dy)>slop){moved=true;handler.removeCallbacks(hold);}if(activity.editing)return true;
                if(!multiple&&Math.abs(dy)>slop&&Math.abs(dy)>Math.abs(dx)*1.3f){providerScroll|=scrollable(getChildAt(0),dy<0?1:-1,false)||scrollable(getChildAt(0),dy<0?-1:1,false);if(providerScroll)return false;if(stack.ids.size()>1){cycling=true;getParent().requestDisallowInterceptTouchEvent(true);new StackMotion(stack,content).drag(dy);return true;}}
            }if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){handler.removeCallbacks(hold);if(velocity!=null){velocity.recycle();velocity=null;}}return cycling;}
        @Override public boolean onTouchEvent(MotionEvent e){int action=e.getActionMasked();if(action==MotionEvent.ACTION_DOWN){start(e);return true;}track(e);
            if(action==MotionEvent.ACTION_POINTER_DOWN){multiple=true;handler.removeCallbacks(hold);if(content.motion!=null)content.motion.cancel();return true;}
            if(action==MotionEvent.ACTION_MOVE){float dx=e.getRawX()-downX,dy=e.getRawY()-downY;if(Math.abs(dx)>8||Math.abs(dy)>8){moved=true;handler.removeCallbacks(hold);}
                // A nonclickable provider can leave DOWN with this wrapper, so no child
                // interception occurs on MOVE. Start the same stack gesture here too.
                if(!cycling&&!multiple&&!activity.editing&&stack.ids.size()>1&&Math.abs(dy)>ViewConfiguration.get(activity).getScaledTouchSlop()&&Math.abs(dy)>Math.abs(dx)*1.3f){providerScroll|=scrollable(getChildAt(0),1,false)||scrollable(getChildAt(0),-1,false);if(!providerScroll){cycling=true;getParent().requestDisallowInterceptTouchEvent(true);new StackMotion(stack,content);}}
                if(cycling&&!multiple&&content.motion!=null)content.motion.drag(e.getRawY()-downY);return true;}
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){handler.removeCallbacks(hold);getParent().requestDisallowInterceptTouchEvent(false);float speed=0;if(velocity!=null){velocity.computeCurrentVelocity(1000);speed=velocity.getYVelocity();velocity.recycle();velocity=null;}if(content.motion!=null)content.motion.settle(speed,action==MotionEvent.ACTION_CANCEL||multiple);else if(action==MotionEvent.ACTION_UP&&activity.editing&&!moved&&!multiple)edit(stack);cycling=false;return true;}return true;}
        @Override protected void onDetachedFromWindow(){handler.removeCallbacksAndMessages(null);if(velocity!=null){velocity.recycle();velocity=null;}super.onDetachedFromWindow();}
    }
    void edit(HomeStore.Stack s){if(dialog!=null)return;show(new Glass.Builder(activity).setTitle(s.name).setItems(new String[]{"Add widget","Choose widget","Resize","Rename",s.page==0?"Move to home":"Move to widgets","Remove current widget","Delete stack"},(v,n)->{
        afterDialog(()->{if(n==0)pick(s);else if(n==1)chooseWidget(s);else if(n==2)resize(s);else if(n==3)rename(s);else if(n==4){int page=1-s.page;int[] at=store.findFree(s,page,s.w,s.h);if(at==null)Style.toast(activity,"No room on that page");else{store.move(s,page,at[0],at[1]);activity.pages.show(page,false);render();}}
        else if(n==5&&!s.ids.isEmpty()){int id=s.ids.remove(Math.floorMod(s.selected,s.ids.size()));host.deleteAppWidgetId(id);store.save();render();}
        else if(n==6)show(new Glass.Builder(activity).setTitle("Delete stack?").setMessage("Removes its widgets from Butler Home.").setPositiveButton("Delete",(d,w)->{store.stacks.remove(s);for(int id:s.ids)host.deleteAppWidgetId(id);if(s.key.equals(store.pendingStack()))cancelPending();store.save();render();}).setNegativeButton("Cancel",null).create());});}).create());}
    private void rename(HomeStore.Stack s){EditText input=new EditText(activity);input.setSingleLine();input.setText(s.name);Style.pad(input,20);show(new Glass.Builder(activity).setTitle("Stack name").setView(input).setPositiveButton("Save",(d,n)->{String name=input.getText().toString().trim();if(!name.isEmpty()){s.name=name;store.save();render();}}).setNegativeButton("Cancel",null).create());}
    private void resize(HomeStore.Stack s){
        LinearLayout body=Style.col(activity);Style.pad(body,20);
        body.addView(Style.text(activity,"Columns × rows. Moves to a free position if needed.",15,Style.MUTED));
        LinearLayout row=Style.row(activity);NumberPicker columns=new NumberPicker(activity),rows=new NumberPicker(activity);
        columns.setMinValue(1);columns.setMaxValue(4);columns.setValue(s.w);columns.setWrapSelectorWheel(false);columns.setContentDescription("Stack columns");
        rows.setMinValue(1);rows.setMaxValue(6);rows.setValue(s.h);rows.setWrapSelectorWheel(false);rows.setContentDescription("Stack rows");
        row.addView(columns,new LinearLayout.LayoutParams(0,-2,1));row.addView(Style.text(activity,"×",22,Style.INK));row.addView(rows,new LinearLayout.LayoutParams(0,-2,1));body.addView(row);
        AlertDialog size=new Glass.Builder(activity).setTitle("Stack dimensions").setView(body).setPositiveButton("Resize",null).setNeutralButton("Fit selected widget",null).setNegativeButton("Cancel",null).create();
        size.setOnShowListener(d->{size.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(!WidgetSizing.fit(activity,s,columns.getValue(),rows.getValue())){Style.toast(activity,"No free rectangle of that size on this page");return;}s.autoSize=false;store.save();render();size.dismiss();});size.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{if(s.ids.isEmpty())return;AppWidgetProviderInfo info=manager.getAppWidgetInfo(s.ids.get(Math.floorMod(s.selected,s.ids.size())));if(info!=null){int[] dims=WidgetSizing.preferred(activity,info);if(!WidgetSizing.fit(activity,s,dims[0],dims[1])){Style.toast(activity,"No free rectangle for this widget");return;}s.autoSize=true;store.save();render();size.dismiss();}});});show(size);
    }
    private void chooseWidget(HomeStore.Stack s){String[] names=new String[s.ids.size()];for(int i=0;i<names.length;i++){AppWidgetProviderInfo p=manager.getAppWidgetInfo(s.ids.get(i));names[i]=p==null?"Unavailable widget":p.loadLabel(activity.getPackageManager());}show(new Glass.Builder(activity).setTitle("Show widget").setSingleChoiceItems(names,s.selected,(d,n)->{s.selected=n;store.save();render();d.dismiss();}).create());}
    void pick(HomeStore.Stack stack){if(dialog!=null)return;if(store.pending()!=-1){pendingMenu();return;}
        ArrayList<AppWidgetProviderInfo> providers=new ArrayList<>(manager.getInstalledProvidersForProfile(android.os.Process.myUserHandle()));providers.removeIf(p->(p.widgetCategory&AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)==0);
        final AlertDialog[] picker={null};WidgetPicker contents=new WidgetPicker(activity,providers,provider->{afterDialog(()->beginBind(stack,provider));picker[0].dismiss();});
        picker[0]=new Glass.Builder(activity).setTitle("Add widget").setView(contents.view).setNegativeButton("Cancel",null).create();show(picker[0]);}
    private void pendingMenu(){show(new Glass.Builder(activity).setTitle("Widget setup unfinished").setItems(new String[]{"Continue setup","Cancel setup"},(d,n)->afterDialog(()->{if(n==0)resumePending();else cancelPending();})).create());}
    String label(AppWidgetProviderInfo p){String app;try{app=activity.getPackageManager().getApplicationLabel(activity.getPackageManager().getReceiverInfo(p.provider,0).applicationInfo).toString();}catch(Exception e){app=p.provider.getPackageName();}return app+" · "+p.loadLabel(activity.getPackageManager());}
    void beginBind(HomeStore.Stack stack,AppWidgetProviderInfo provider){if(store.pending()!=-1)return;if(stack.ids.isEmpty()&&stack.autoSize){int[] size=WidgetSizing.preferred(activity,provider);if(!WidgetSizing.fit(activity,stack,size[0],size[1])){Style.toast(activity,"No free space for this widget");return;}}int id=host.allocateAppWidgetId();store.pending(id,stack.key);store.prefs.edit().putString("pendingProvider",provider.provider.flattenToString()).commit();
        try{if(manager.bindAppWidgetIdIfAllowed(id,provider.getProfile(),provider.provider,new Bundle()))configure(id);else activity.startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID,id).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER,provider.provider).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE,provider.getProfile()),BIND);}catch(Exception e){cancelPending();error("Couldn't add this widget",e);}}
    private void configure(int id){AppWidgetProviderInfo info=manager.getAppWidgetInfo(id);if(info==null){cancelPending();return;}
        if(info.configure!=null){try{ActivityOptions options=ActivityOptions.makeBasic();if(Build.VERSION.SDK_INT>=34)options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);host.startAppWidgetConfigureActivityForResult(activity,id,0,CONFIGURE,options.toBundle());}catch(Exception e){cancelPending();error("Widget setup couldn't open",e);}}else finishPending();}
    void result(int request,int result,Intent data){if(request!=BIND&&request!=CONFIGURE)return;int id=store.pending();if(id==-1)return;
        if(result!=Activity.RESULT_OK){cancelPending();return;}if(request==BIND)configure(id);else finishPending();}
    private void finishPending(){int id=store.pending();HomeStore.Stack stack=store.find(store.pendingStack());if(id<0)return;if(stack==null||manager.getAppWidgetInfo(id)==null){cancelPending();return;}
        if(!stack.ids.contains(id))stack.ids.add(id);stack.selected=stack.ids.indexOf(id);AppWidgetProviderInfo p=manager.getAppWidgetInfo(id);store.save();store.clearPending();activity.pages.show(stack.page,false);render();}
    void cancelPending(){int id=store.pending();store.clearPending();if(id!=-1)host.deleteAppWidgetId(id);render();}
    private void resumePending(){int id=store.pending();if(id==-1)return;if(manager.getAppWidgetInfo(id)!=null){configure(id);return;}HomeStore.Stack s=store.find(store.pendingStack());String provider=store.prefs.getString("pendingProvider","");cancelPending();if(s!=null)for(AppWidgetProviderInfo p:manager.getInstalledProviders())if(p.provider.flattenToString().equals(provider)){beginBind(s,p);return;}}
}
