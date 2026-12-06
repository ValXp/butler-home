package dev.butlerhome.launcher;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.widget.ImageView;
import java.io.PrintWriter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntSupplier;
import org.json.*;

/** Bounded, local-only return metadata. Never captures display pixels or app contents. */
final class HomeReturnDiagnostics {
    static final String TAG="ButlerHomeReturn",DUMP_ARGUMENT="--butler-return-diagnostics";
    static final int MAX_RETURNS=24,MAX_DRAWS=600,MAX_EVENTS=24;
    private static final long CAPTURE_NS=6_000_000_000L,EVENT_NS=10_000_000_000L;
    private static final AtomicLong IDS=new AtomicLong();
    private final Activity activity;
    private final Handler main=new Handler(Looper.getMainLooper());
    private View root,dock;private ViewGroup icons;private IntSupplier selectedCount;
    private Session current;private boolean stopped,paused,leftWindow,userLeaving,windowFocused,metricsAttached;
    private final Window.OnFrameMetricsAvailableListener metrics=(window,frame,dropped)->onMetrics(frame,dropped);

    HomeReturnDiagnostics(Activity activity,long began,long wall){
        this.activity=activity;
        current=new Session("cold_activity",began,wall);
    }
    void attach(View root,View dock,ViewGroup icons,IntSupplier selectedCount){
        this.root=root;this.dock=dock;this.icons=icons;this.selectedCount=selectedCount;
        root.getViewTreeObserver().addOnPreDrawListener(()->{onPreDraw();return true;});
    }
    long enter(String event){
        long now=SystemClock.elapsedRealtimeNanos();
        if(event.equals("start")||event.equals("resume")||event.equals("intent")){
            // ColorOS can deliver intent + pause/resume twice for one HOME input.
            // A real STOP is a strong boundary, including very rapid returns.
            if(stopped||leftWindow||userLeaving){
                current=new Session("warm_return",now,System.currentTimeMillis());
            }
            stopped=false;paused=false;leftWindow=false;userLeaving=false;
            if(!current.closed&&!metricsAttached){
                activity.getWindow().addOnFrameMetricsAvailableListener(metrics,main);metricsAttached=true;
            }
        }
        return now;
    }
    void leave(String event,long began){
        Session session=current;long now=SystemClock.elapsedRealtimeNanos();
        if(session.events.size()<MAX_EVENTS&&(now-session.anchorNs<EVENT_NS||event.equals("stop"))){
            session.events.add(new Event(event,began,now));
        }
        if(event.equals("pause")){paused=true;if(!windowFocused&&session.hadFocus)leftWindow=true;}
        if(event.equals("stop")){
            stopped=true;session.closed=true;if(root!=null)session.last=new State(root,dock,icons,selectedCount.getAsInt());detachMetrics();flush(session,true);
        }else if(now-session.anchorNs<EVENT_NS&&session.firstCommitNs>0){flush(session,false);}
    }
    void leaving(){userLeaving=true;}
    void focus(boolean focused,long began){windowFocused=focused;if(focused)current.hadFocus=true;else if(paused||userLeaving)leftWindow=true;leave(focused?"focus_gained":"focus_lost",began);}
    void destroy(){detachMetrics();}
    private void detachMetrics(){if(metricsAttached){activity.getWindow().removeOnFrameMetricsAvailableListener(metrics);metricsAttached=false;}}
    private boolean capturing(Session session){
        if(session.closed)return false;
        if(SystemClock.elapsedRealtimeNanos()-session.anchorNs>CAPTURE_NS||session.draws>=MAX_DRAWS){
            session.closed=true;detachMetrics();flush(session,false);return false;
        }
        return true;
    }
    private void onPreDraw(){
        Session session=current;if(root==null||!capturing(session))return;
        long now=SystemClock.elapsedRealtimeNanos();session.draws++;
        State state=new State(root,dock,icons,selectedCount.getAsInt());session.last=state;
        if(session.initial==null)session.initial=state;
        if(session.firstDrawNs==0){
            session.firstDrawNs=now;
            registerCommit(session,false);
        }
        if(state.ready){
            session.readyDraws++;
            if(session.firstReadyNs==0){session.firstReadyNs=now;session.ready=state;registerCommit(session,true);}
        }else if(session.readyDraws>0){session.notReadyAfterReady++;}
    }
    private void registerCommit(Session session,boolean ready){
        if(!root.isHardwareAccelerated()){
            session.commitStatus="unavailable_software_rendering";
            main.post(()->flush(session,false));return;
        }
        session.commitStatus="hardware_submission_not_presentation";
        root.getViewTreeObserver().registerFrameCommitCallback(()->{
            long at=SystemClock.elapsedRealtimeNanos();
            main.post(()->{
                if(ready&&session.readyCommitNs==0){session.readyCommitNs=at;session.readyDurableRequested=true;}
                if(!ready&&session.firstCommitNs==0){session.firstCommitNs=at;session.firstDurableRequested=true;}
                flush(session,false);
            });
        });
    }
    private void onMetrics(FrameMetrics frame,int dropped){
        Session session=current;if(!capturing(session)||session.metricFrames>=MAX_DRAWS)return;
        long intended=frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP),now=System.nanoTime();
        long total=frame.getMetric(FrameMetrics.TOTAL_DURATION);
        // Reject unavailable/stale OEM values rather than inventing a presented time.
        if(intended<session.uptimeNs-50_000_000L||intended>now+50_000_000L||total<0||total>10_000_000_000L){session.invalidMetrics++;return;}
        session.metricFrames++;session.droppedReports+=dropped;
        session.totalNs+=total;session.maxTotalNs=Math.max(session.maxTotalNs,total);
        session.maxLayoutNs=Math.max(session.maxLayoutNs,frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION));
        session.maxDrawNs=Math.max(session.maxDrawNs,frame.getMetric(FrameMetrics.DRAW_DURATION));
        session.maxSwapNs=Math.max(session.maxSwapNs,frame.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION));
        if(Build.VERSION.SDK_INT>=31)session.maxGpuNs=Math.max(session.maxGpuNs,frame.getMetric(FrameMetrics.GPU_DURATION));
        if(Build.VERSION.SDK_INT>=36){long id=frame.getMetric(FrameMetrics.FRAME_TIMELINE_VSYNC_ID);if(id>=0)session.lastVsyncId=id;}
        if(session.metricFrames==8||session.metricFrames==MAX_DRAWS)flush(session,false);
    }
    private void flush(Session session,boolean last){
        session.finalRequested|=last;
        // No serialization/logging/disk work is placed in the pre-draw path.
        if(session.flushQueued||(!last&&session.firstCommitNs==0&&session.commitStatus.equals("pending")))return;
        if(!last&&!session.readyDurableRequested&&!session.firstDurableRequested&&session.flushes>=5)return;
        session.flushQueued=true;
        main.post(()->{
            session.flushQueued=false;boolean finalWrite=session.finalRequested,readyWrite=session.readyDurableRequested||session.firstDurableRequested;
            session.finalRequested=false;session.readyDurableRequested=false;session.firstDurableRequested=false;
            if(session.flushes>=6&&!finalWrite&&!readyWrite)return;
            session.flushes++;
            String record=session.json().toString();
            Store.initialize(activity.getApplicationContext());
            Store.save(session.id,record,finalWrite||readyWrite||session.flushes==1);
            if(!session.logged||finalWrite&&!session.loggedFinal){
                session.logged=true;session.loggedFinal|=finalWrite;
                // One initial and one final compact log entry per return at most.
                String summary=session.summary().toString();Store.log(summary);
            }
        });
    }
    void dump(PrintWriter out){
        out.println("BUTLER_HOME_RETURN_DIAGNOSTICS_BEGIN");
        out.println("schema=1 ring_limit=24 app_state_and_submission_only actual_presentation=unavailable");
        out.println(Store.records);
        out.println("BUTLER_HOME_RETURN_DIAGNOSTICS_END");
    }
    private static final class Event {
        final String name;final long begin,end;
        Event(String n,long b,long e){name=n;begin=b;end=e;}
    }
    private static final class State {
        final int visibility,windowVisibility,selected,slots,readyIcons,left,top,right,bottom;
        final float alpha;final boolean attached,globalVisible,focused,ready;
        State(View root,View dock,ViewGroup icons,int selected){
            visibility=dock.getVisibility();windowVisibility=root.getWindowVisibility();alpha=dock.getAlpha();
            attached=dock.isAttachedToWindow();focused=root.hasWindowFocus();this.selected=selected;
            Rect visible=new Rect();globalVisible=dock.getGlobalVisibleRect(visible);
            left=visible.left;top=visible.top;right=visible.right;bottom=visible.bottom;
            int count=0,loaded=0;
            for(int i=0;i<icons.getChildCount();i++){
                View item=icons.getChildAt(i);if(!(item instanceof ViewGroup))continue;
                ViewGroup group=(ViewGroup)item;
                for(int j=0;j<group.getChildCount();j++)if(group.getChildAt(j) instanceof ImageView){
                    count++;ImageView image=(ImageView)group.getChildAt(j);
                    if(image.getDrawable()!=null&&image.getWidth()>0&&image.getHeight()>0)loaded++;
                }
            }
            slots=count;readyIcons=loaded;
            ready=selected>0&&slots>0&&readyIcons==slots&&attached&&visibility==View.VISIBLE&&windowVisibility==View.VISIBLE&&alpha>0&&globalVisible&&right>left&&bottom>top;
        }
        JSONObject json(){JSONObject json=new JSONObject();put(json,"visibility",visibility);put(json,"windowVisibility",windowVisibility);put(json,"alpha",alpha);put(json,"attached",attached);put(json,"focused",focused);put(json,"globalVisible",globalVisible);put(json,"rect",new JSONArray().put(left).put(top).put(right).put(bottom));put(json,"selectedIcons",selected);put(json,"iconSlots",slots);put(json,"readyIcons",readyIcons);put(json,"appStateReady",ready);return json;}
    }
    private static final class Session {
        final String id,kind;final long anchorNs,wallMs,uptimeNs;
        final ArrayList<Event> events=new ArrayList<>();
        long firstDrawNs,firstReadyNs,firstCommitNs,readyCommitNs,totalNs,maxTotalNs,maxLayoutNs=-1,maxDrawNs=-1,maxSwapNs=-1,maxGpuNs=-1,lastVsyncId=-1;
        int draws,readyDraws,notReadyAfterReady,metricFrames,invalidMetrics,droppedReports,flushes;
        boolean closed,flushQueued,finalRequested,logged,loggedFinal,hadFocus,readyDurableRequested,firstDurableRequested;
        String commitStatus="pending";State initial,ready,last;
        Session(String kind,long at,long wall){
            this.kind=kind;anchorNs=at;wallMs=wall;
            // Align the uptime clock with the elapsed-realtime origin; no device ID.
            long elapsedNow=SystemClock.elapsedRealtimeNanos();
            uptimeNs=System.nanoTime()-(elapsedNow-at);
            id=Long.toString(at,36)+"-"+IDS.incrementAndGet();
        }
        JSONObject summary(){
            JSONObject json=new JSONObject();
            put(json,"id",id);put(json,"kind",kind);
            put(json,"wallAnchorMs",wallMs);put(json,"elapsedAnchorNs",anchorNs);put(json,"uptimeAnchorNs",uptimeNs);
            put(json,"firstPreDrawMs",relative(firstDrawNs));put(json,"dockReadyPreDrawMs",relative(firstReadyNs));
            put(json,"firstSubmissionMs",relative(firstCommitNs));put(json,"dockReadySubmissionMs",relative(readyCommitNs));
            put(json,"commitStatus",commitStatus);put(json,"actualPresentation","unavailable");
            put(json,"draws",draws);if(last!=null)put(json,"dock",last.json());
            return json;
        }
        JSONObject json(){
            JSONObject json=summary();
            put(json,"api",Build.VERSION.SDK_INT);put(json,"closed",closed);
            put(json,"readyDraws",readyDraws);put(json,"notReadyDrawsAfterReady",notReadyAfterReady);
            put(json,"initialDock",initial==null?JSONObject.NULL:initial.json());
            put(json,"firstReadyDock",ready==null?JSONObject.NULL:ready.json());
            JSONArray stages=new JSONArray();
            for(Event event:events){
                JSONObject stage=new JSONObject();
                put(stage,"event",event.name);put(stage,"atMs",(event.begin-anchorNs)/1e6);
                put(stage,"durationMs",(event.end-event.begin)/1e6);stages.put(stage);
            }
            put(json,"lifecycle",stages);
            JSONObject frame=new JSONObject();
            put(frame,"source","Window.FrameMetrics; not compositor presentation");
            put(frame,"count",metricFrames);put(frame,"invalidOrUnavailable",invalidMetrics);
            put(frame,"droppedReports",droppedReports);
            put(frame,"meanTotalMs",metricFrames==0?JSONObject.NULL:totalNs/1e6/metricFrames);
            put(frame,"maxTotalMs",maxTotalNs/1e6);put(frame,"maxLayoutMs",metricValue(maxLayoutNs));
            put(frame,"maxDrawMs",metricValue(maxDrawNs));put(frame,"maxSwapMs",metricValue(maxSwapNs));
            put(frame,"maxGpuMs",metricValue(maxGpuNs));put(frame,"lastFrameTimelineVsyncId",lastVsyncId<0?JSONObject.NULL:lastVsyncId);
            put(json,"frameMetrics",frame);
            return json;
        }
        Object relative(long at){return at==0?JSONObject.NULL:(at-anchorNs)/1e6;}
    }

    private static Object metricValue(long ns){return ns<0?JSONObject.NULL:ns/1e6;}
    private static void put(JSONObject json,String key,Object value){try{json.put(key,value);}catch(JSONException impossible){throw new IllegalStateException(impossible);}}
    private static final class Store {
        private static final ExecutorService IO=Executors.newSingleThreadExecutor();
        private static SharedPreferences prefs;private static boolean initialized;
        static volatile String records="[]";
        static synchronized void initialize(Context context){
            if(initialized)return;initialized=true;
            IO.execute(()->{
                try{
                    prefs=context.getSharedPreferences("home_return_diagnostics",0);
                    records=trim(new JSONArray(prefs.getString("returns","[]"))).toString();
                }catch(Exception unavailable){records="[]";Log.w(TAG,"diagnostic_store_unavailable");}
            });
        }
        static JSONArray trim(JSONArray all){
            JSONArray bounded=new JSONArray();int start=Math.max(0,all.length()-MAX_RETURNS);
            for(int i=start;i<all.length();i++)bounded.put(all.opt(i));
            return bounded;
        }
        static void save(String id,String record,boolean durable){
            IO.execute(()->{
                try{
                    JSONArray old=new JSONArray(records),next=new JSONArray();
                    JSONObject updated=new JSONObject(record);boolean replaced=false;
                    for(int i=0;i<old.length();i++){
                        JSONObject value=old.optJSONObject(i);if(value==null)continue;
                        if(id.equals(value.optString("id"))){next.put(updated);replaced=true;}
                        else next.put(value);
                    }
                    if(!replaced)next.put(updated);
                    records=trim(next).toString();
                    // First submission, first ready submission and final stop only.
                    if(durable&&prefs!=null)prefs.edit().putString("returns",records).commit();
                }catch(Exception unavailable){Log.w(TAG,"diagnostic_store_unavailable");}
            });
        }
        static void log(String summary){IO.execute(()->Log.i(TAG,summary));}
    }
}
