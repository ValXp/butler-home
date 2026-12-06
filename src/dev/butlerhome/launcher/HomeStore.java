package dev.butlerhome.launcher;

import android.content.*;
import org.json.*;
import java.util.*;

/** Local layout only. Existing v0.1 widget IDs and dock order are retained. */
final class HomeStore {
    static final int COLS=4,HOME_ROWS=6;
    static class Placement {
        String key=UUID.randomUUID().toString();int page=1,x,y,w=1,h=1;
    }
    static final class Stack extends Placement {
        String name="Widgets";ArrayList<Integer> ids=new ArrayList<>();int maxHostHeightPx,selected,height=240;boolean autoSize=true;
        Stack(){page=0;w=4;h=2;}
    }
    static final class Icon extends Placement {String component;}
    final android.content.SharedPreferences prefs;
    final ArrayList<String> dock=new ArrayList<>();
    final ArrayList<Stack> stacks=new ArrayList<>();final ArrayList<Icon> icons=new ArrayList<>();
    HomeStore(Context c){prefs=c.getSharedPreferences("layout",0);load();}
    void load(){
        try{JSONArray a=new JSONArray(prefs.getString("dock","[]"));for(int i=0;i<a.length();i++){String id=a.getString(i);if(!dock.contains(id))dock.add(id);}}
        catch(JSONException e){android.util.Log.e("ButlerHome","Invalid dock state",e);}
        try{JSONArray a=new JSONArray(prefs.getString("stacks","[]"));for(int i=0;i<a.length();i++){
            JSONObject o=a.getJSONObject(i);Stack s=new Stack();readPosition(o,s);s.key=o.getString("key");s.name=o.optString("name","Widgets");s.selected=o.optInt("selected");s.autoSize=o.optBoolean("autoSize",false);s.height=Math.max(120,Math.min(600,o.optInt("height",240)));
            if(!o.has("page")){s.page=0;s.y=i*2;s.h=Math.max(1,Math.min(4,Math.round(s.height/120f)));}
            JSONArray ids=o.getJSONArray("ids");for(int j=0;j<ids.length();j++)if(!s.ids.contains(ids.getInt(j)))s.ids.add(ids.getInt(j));stacks.add(s);
        }}catch(JSONException e){android.util.Log.e("ButlerHome","Invalid widget state",e);}
        try{JSONArray a=new JSONArray(prefs.getString("icons","[]"));for(int i=0;i<a.length();i++){JSONObject o=a.getJSONObject(i);Icon icon=new Icon();readPosition(o,icon);icon.component=o.getString("component");icons.add(icon);}}
        catch(JSONException e){android.util.Log.e("ButlerHome","Invalid icon state",e);}
        // Repair older/invalid overlaps deterministically, without discarding IDs.
        ArrayList<Placement> accepted=new ArrayList<>();for(Placement p:placements()){
            if(!vacant(p,p.page,p.x,p.y,p.w,p.h,accepted)){int[] free=findFree(p,p.page,p.w,p.h,accepted);if(free==null){p.page=0;free=findFree(p,0,p.w,p.h,accepted);}p.x=free[0];p.y=free[1];}accepted.add(p);
        }
        save();
    }
    private void readPosition(JSONObject o,Placement p){p.key=o.optString("key",p.key);p.page=o.optInt("page",p.page)==0?0:1;p.x=Math.max(0,Math.min(3,o.optInt("x")));p.y=Math.max(0,o.optInt("y"));p.w=Math.max(1,Math.min(4,o.optInt("w",p.w)));p.h=Math.max(1,Math.min(6,o.optInt("h",p.h)));}
    ArrayList<Placement> placements(){ArrayList<Placement> out=new ArrayList<>();out.addAll(stacks);out.addAll(icons);return out;}
    boolean vacant(Placement moving,int page,int x,int y,int w,int h){return vacant(moving,page,x,y,w,h,placements());}
    private boolean vacant(Placement moving,int page,int x,int y,int w,int h,List<Placement> all){
        if(x<0||y<0||x+w>COLS||page==1&&y+h>HOME_ROWS)return false;
        for(Placement p:all)if(p!=moving&&p.page==page&&x<p.x+p.w&&x+w>p.x&&y<p.y+p.h&&y+h>p.y)return false;return true;
    }
    int[] findFree(Placement p,int page,int w,int h){return findFree(p,page,w,h,placements());}
    private int[] findFree(Placement p,int page,int w,int h,List<Placement> all){int end=page==1?HOME_ROWS:Math.max(12,all.size()*6+6);for(int y=0;y<end;y++)for(int x=0;x<COLS;x++)if(vacant(p,page,x,y,w,h,all))return new int[]{x,y};return null;}
    boolean move(Placement p,int page,int x,int y){if(!vacant(p,page,x,y,p.w,p.h))return false;p.page=page;p.x=x;p.y=y;save();return true;}
    Stack addStack(int page){Stack s=new Stack();s.w=1;s.h=1;int[] at=findFree(s,page,s.w,s.h);if(at==null)return null;s.page=page;s.x=at[0];s.y=at[1];stacks.add(s);save();return s;}
    Icon addIcon(String component,int x,int y){Icon icon=new Icon();icon.component=component;icon.x=x;icon.y=y;if(!vacant(icon,1,x,y,1,1)){int[] free=findFree(icon,1,1,1);if(free==null)return null;icon.x=free[0];icon.y=free[1];}icons.add(icon);save();return icon;}
    void save(){
        JSONArray a=new JSONArray(),b=new JSONArray();try{
            for(Stack s:stacks){JSONObject o=position(s);o.put("autoSize",s.autoSize).put("name",s.name).put("selected",s.selected).put("height",s.height).put("ids",new JSONArray(s.ids));a.put(o);}
            for(Icon icon:icons)b.put(position(icon).put("component",icon.component));
        }catch(JSONException e){throw new IllegalStateException(e);}
        String dockJson=new JSONArray(dock).toString(),stacksJson=a.toString(),iconsJson=b.toString();
        // A normal Home recreation is a read, not a synchronous fsync of the same layout.
        if(prefs.getInt("schema",0)==3&&dockJson.equals(prefs.getString("dock",""))
                &&stacksJson.equals(prefs.getString("stacks",""))&&iconsJson.equals(prefs.getString("icons","")))return;
        prefs.edit().putString("dock",dockJson).putString("stacks",stacksJson).putString("icons",iconsJson).putInt("schema",3).apply();
    }
    private JSONObject position(Placement p)throws JSONException{return new JSONObject().put("key",p.key).put("page",p.page).put("x",p.x).put("y",p.y).put("w",p.w).put("h",p.h);}
    Stack find(String key){for(Stack s:stacks)if(s.key.equals(key))return s;return null;}
    int pending(){return prefs.getInt("pendingId",-1);}
    void pending(int id,String key){prefs.edit().putInt("pendingId",id).putString("pendingStack",key).commit();}
    void clearPending(){prefs.edit().remove("pendingId").remove("pendingStack").remove("pendingProvider").commit();}
    String pendingStack(){return prefs.getString("pendingStack","");}
}
