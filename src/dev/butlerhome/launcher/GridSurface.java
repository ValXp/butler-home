package dev.butlerhome.launcher;

import android.content.*;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.*;

/** The grid is visible only while editing. Collision checks use persisted cells. */
final class GridSurface extends ViewGroup {
    final HomeActivity activity;final int page;private int rows=HomeStore.HOME_ROWS,baseHeight,gridWidth,editorClearance,renderGeneration;
    private float blankX,blankY;private boolean shadeGesture;
    private int hoverX=-1,hoverY=-1;private HomeActivity.DragItem dragging;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    GridSurface(HomeActivity a,int p){super(a);activity=a;page=p;setWillNotDraw(false);setClipChildren(false);setLongClickable(true);setOnLongClickListener(v->{activity.setEditing(true);return true;});
        setOnDragListener((v,event)->{
            Object local=event.getLocalState();if(!(local instanceof HomeActivity.DragItem))return false;HomeActivity.DragItem item=(HomeActivity.DragItem)local;
            switch(event.getAction()){
                case DragEvent.ACTION_DRAG_STARTED:dragging=item;return page==1||item.placement!=null;
                case DragEvent.ACTION_DRAG_LOCATION:hoverX=Math.max(0,Math.min(3,(int)(event.getX()/cellW())));hoverY=rowAt(event.getY());invalidate();return true;
                case DragEvent.ACTION_DROP:int x=Math.max(0,Math.min(3,(int)(event.getX()/cellW()))),y=rowAt(event.getY());boolean ok;
                    if(item.placement==null){ok=page==1&&activity.store.addIcon(item.component,x,y)!=null;}else ok=activity.store.move(item.placement,page,x,y);
                    if(!ok)Style.toast(activity,"That space is occupied");hoverX=hoverY=-1;post(activity::renderLayout);return ok;
                case DragEvent.ACTION_DRAG_EXITED:hoverX=hoverY=-1;invalidate();return true;
                case DragEvent.ACTION_DRAG_ENDED:hoverX=hoverY=-1;dragging=null;invalidate();return true;
                default:return true;
            }
        });
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        // Only touches unclaimed by child widgets arrive here. Never intercept provider gestures.
        if(Companion.ENABLED&&page==1&&!activity.editing){int action=event.getActionMasked();if(action==MotionEvent.ACTION_DOWN){blankX=event.getX();blankY=event.getY();shadeGesture=false;}
            if(action==MotionEvent.ACTION_MOVE){float dx=event.getX()-blankX,dy=event.getY()-blankY;if(dy>Style.dp(activity,24)&&dy>Math.abs(dx)*1.5f){shadeGesture=true;cancelLongPress();getParent().requestDisallowInterceptTouchEvent(true);}}
            if(action==MotionEvent.ACTION_UP&&shadeGesture){shadeGesture=false;if(event.getY()-blankY>Style.dp(activity,64))activity.openNotifications();return true;}
            if(action==MotionEvent.ACTION_CANCEL)shadeGesture=false;
        }return super.onTouchEvent(event);
    }
    void editorClearance(int pixels){if(editorClearance!=pixels){editorClearance=pixels;requestLayout();}}
    void render(){
        WidgetScroll scroll=getParent() instanceof WidgetScroll?(WidgetScroll)getParent():null;int y=scroll==null?0:scroll.getScrollY(),ticket=++renderGeneration;
        removeAllViews();rows=HomeStore.HOME_ROWS;
        // Empty placements retain their cells in both modes, even without a normal tile.
        for(HomeStore.Placement p:activity.store.placements())if(p.page==page){rows=Math.max(rows,p.y+p.h);if(p instanceof HomeStore.Stack&&((HomeStore.Stack)p).ids.isEmpty()&&!activity.editing)continue;
            View tile=p instanceof HomeStore.Stack?activity.widgets.tile((HomeStore.Stack)p):activity.iconTile((HomeStore.Icon)p);tile.setTag(p);addView(tile);}
        requestLayout();invalidate();if(scroll!=null)scroll.post(()->{if(ticket==renderGeneration)scroll.scrollTo(0,y);});
    }
    /** App discovery cannot change widget placements or provider content. */
    void refreshIcons(){
        for(int i=0;i<getChildCount();i++){
            View old=getChildAt(i);Object placement=old.getTag();
            if(!(placement instanceof HomeStore.Icon))continue;
            View icon=activity.iconTile((HomeStore.Icon)placement);icon.setTag(placement);
            removeViewAt(i);addView(icon,i);
        }
    }
    private float[] rowOffsets=new float[0];
    float topOf(int row){
        if(row<0)return 0;
        if(row<rowOffsets.length)return rowOffsets[row];
        int last=rowOffsets.length-1;
        return last<0?row*cellH():rowOffsets[last]+(row-last)*cellH();
    }
    int rowAt(float y){
        int row=0;while(row<rows&&topOf(row+1)<=y)row++;
        return row==rows?row+(int)(Math.max(0,y-topOf(row))/cellH()):row;
    }
    private void measureRows(){
        rowOffsets=new float[rows+1];
        float[] heights=new float[rows];Arrays.fill(heights,cellH());
        if(page==0)for(HomeStore.Placement p:activity.store.placements()){
            if(p.page!=page)continue;
            if(!(p instanceof HomeStore.Stack))continue;
            HomeStore.Stack stack=(HomeStore.Stack)p;
            if(stack.w!=4||stack.ids.isEmpty()||android.os.Build.VERSION.SDK_INT<31)continue;
            if(stack.maxHostHeightPx<=0)continue;
            float cap=(stack.maxHostHeightPx+Style.dp(activity,8))/(float)p.h;
            for(int row=p.y;row<p.y+p.h;row++)heights[row]=Math.min(heights[row],cap);
        }
        for(int i=0;i<rows;i++)rowOffsets[i+1]=rowOffsets[i]+heights[i];
    }
    private int horizontalInset(int columns){return Style.dp(activity,page==0&&columns==4?12:4);}
    Rect bounds(int x,int y,int w,int h){int left=Math.round(x*cellW())+horizontalInset(w),top=Math.round(topOf(y))+Style.dp(activity,4);return new Rect(left,top,left+Math.max(1,Math.round(gridWidth*w/4f)-2*horizontalInset(w)),top+Math.max(1,Math.round(topOf(y+h)-topOf(y))-Style.dp(activity,8)));}
    Rect bounds(HomeStore.Placement p){return bounds(p.x,p.y,p.w,p.h);}
    private int scrollClearance(){if(page!=0||editorClearance==0)return 0;int last=0;for(HomeStore.Placement p:activity.store.placements())if(p.page==page)last=Math.max(last,bounds(p).bottom);int normalHeight=Math.max(baseHeight,Math.round(topOf(rows)));return last>normalHeight-editorClearance?editorClearance:0;}
    float cellW(){return gridWidth/(float)HomeStore.COLS;}
    float cellH(){return Math.max(1,Math.min(Math.max(1,baseHeight)/(float)HomeStore.HOME_ROWS,cellW()));}
    @Override protected void onMeasure(int w,int h){int width=MeasureSpec.getSize(w);gridWidth=width;int offered=MeasureSpec.getSize(h);if(page==1||baseHeight==0)baseHeight=Math.max(Style.dp(activity,480),offered);measureRows();int height=page==1?offered:Math.max(baseHeight,Math.round(topOf(rows))+scrollClearance());setMeasuredDimension(width,height);
        for(int i=0;i<getChildCount();i++){View child=getChildAt(i);HomeStore.Placement p=(HomeStore.Placement)child.getTag();Rect at=bounds(p);child.measure(MeasureSpec.makeMeasureSpec(at.width(),MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(at.height(),MeasureSpec.EXACTLY));}}
    void viewport(int height){if(page==0&&height>0&&baseHeight!=height){baseHeight=height;post(this::requestLayout);}}
    @Override protected void onLayout(boolean ch,int l,int t,int r,int b){for(int i=0;i<getChildCount();i++){View child=getChildAt(i);Rect at=bounds((HomeStore.Placement)child.getTag());child.layout(at.left,at.top,at.right,at.bottom);}}
    @Override protected void onDraw(Canvas c){super.onDraw(c);if(!activity.editing)return;paint.setColor(0x44ffffff);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Style.dp(activity,1));
        if(page==0){for(HomeStore.Placement p:activity.store.placements())if(p.page==page)c.drawRoundRect(new RectF(bounds(p)),Style.dp(activity,16),Style.dp(activity,16),paint);}
        else for(int y=0;y<rows;y++)for(int x=0;x<4;x++)c.drawRoundRect(x*cellW()+8,topOf(y)+8,(x+1)*cellW()-8,topOf(y+1)-8,18,18,paint);
        if(hoverX>=0&&dragging!=null){int w=dragging.placement==null?1:dragging.placement.w,h=dragging.placement==null?1:dragging.placement.h;paint.setStyle(Paint.Style.FILL);paint.setColor(activity.store.vacant(dragging.placement,page,hoverX,hoverY,w,h)?0x668fd6b1:0x66d68f8f);c.drawRoundRect(new RectF(bounds(hoverX,hoverY,w,h)),Style.dp(activity,16),Style.dp(activity,16),paint);}}
    /** Widget gestures belong to the stack; blank margins can scroll the page. */
    static final class WidgetScroll extends ScrollView {
        final GridSurface grid;private boolean childGesture;
        WidgetScroll(HomeActivity a,GridSurface g){super(a);grid=g;setFillViewport(true);setClipToPadding(false);setVerticalScrollBarEnabled(false);addView(g,new FrameLayout.LayoutParams(-1,-2));setOnLongClickListener(v->{a.setEditing(true);return true;});}
        @Override public boolean onInterceptTouchEvent(MotionEvent e){if(e.getActionMasked()==MotionEvent.ACTION_DOWN){childGesture=false;for(int i=0;i<grid.getChildCount();i++){View v=grid.getChildAt(i);if(e.getX()>=v.getLeft()&&e.getX()<v.getRight()&&e.getY()+getScrollY()>=v.getTop()&&e.getY()+getScrollY()<v.getBottom()){childGesture=true;break;}}}return !childGesture&&super.onInterceptTouchEvent(e);}
        @Override protected void onSizeChanged(int w,int h,int ow,int oh){super.onSizeChanged(w,h,ow,oh);grid.viewport(h);}
    }
}
