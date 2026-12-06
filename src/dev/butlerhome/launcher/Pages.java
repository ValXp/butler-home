package dev.butlerhome.launcher;
import android.content.Context;
import android.view.*;
import android.widget.Scroller;

/** Widget page at left, stationary home, and a right-hand overlay drawer. */
final class Pages extends android.view.ViewGroup {
    int page=1;private float downX,downY;private int origin;private boolean dragging,blocked,outside;
    private int drawerTop,firstGesturePage;private boolean drawerKeyboard;
    private final Scroller scroller;private final int slop;private int homeBottom,lastWidth,keyboardInset;private VelocityTracker velocity;
    Runnable changed=()->{},scrolled=()->{};
    Pages(Context c){super(c);setChildrenDrawingOrderEnabled(true);scroller=new Scroller(c,new android.view.animation.PathInterpolator(.2f,.8f,.2f,1));slop=ViewConfiguration.get(c).getScaledTouchSlop();}
    int drawerWidth(){return Math.min(Style.dp(getContext(),240),Math.round(getWidth()*.56f));}
    float drawerProgress(){return getWidth()==0?0:Math.max(0,Math.min(1,(getScrollX()-getWidth())/(float)getWidth()));}
    private float physical(float scroll){float w=getWidth();return scroll<=w?scroll:w+(scroll-w)*drawerWidth()/Math.max(1,w);}
    private float logical(float position){float w=getWidth();return position<=w?position:w+(position-w)*w/Math.max(1,drawerWidth());}
    void show(int p,boolean animate){page=Math.max(0,Math.min(2,p));int dest=page*getWidth();scroller.abortAnimation();if(animate&&android.animation.ValueAnimator.areAnimatorsEnabled()){scroller.startScroll(getScrollX(),0,dest-getScrollX(),0,240);postInvalidateOnAnimation();}else scrollTo(dest,0);changed.run();}
    void keyboardInset(int pixels){
        boolean before=drawerKeyboard;
        if(pixels==0)drawerKeyboard=false;else if(page==2)drawerKeyboard=true;
        if(keyboardInset==pixels&&before==drawerKeyboard)return;
        keyboardInset=pixels;
        requestLayout();
        transforms();
    }
    void widgetKeyboard(){if(drawerKeyboard){drawerKeyboard=false;requestLayout();}}
    void homeBottom(int pixels){if(homeBottom!=pixels){homeBottom=pixels;requestLayout();}}
    private void transforms(){
        if(getChildCount()<3)return;int displacement=Math.max(0,getScrollX()-getWidth());
        View home=getChildAt(1);home.setTranslationX(displacement);
        getChildAt(2).setTranslationX(displacement*(1-drawerWidth()/(float)Math.max(1,getWidth())));
        // Transparent drawer stays above the stationary home and dock for touch.
        home.setClipBounds(null);
        if(getChildCount()>3){View dock=getChildAt(3);dock.setTranslationX(displacement);dock.setTranslationY(keyboardInset);dock.setClipBounds(null);}
    }
    @Override protected int getChildDrawingOrder(int count,int position){if(count==4){if(position==2)return 3;if(position==3)return 2;}return position;}
    @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){super.onScrollChanged(x,y,oldX,oldY);transforms();scrolled.run();}
    @Override protected void onMeasure(int w,int h){
        super.onMeasure(w,h);
        int width=getMeasuredWidth(),height=getMeasuredHeight();
        // The keyboard already covers part (or all) of the reserved dock area.
        int drawerBottom=Math.max(0,homeBottom-keyboardInset);
        // Align the panel with the former start of the lower alphabet rail.
        // When the keyboard or a short window needs that space, keep results reachable.
        int edge=Style.dp(getContext(),8);
        int available=Math.max(0,height-drawerBottom);
        int normalTop=edge+Math.max(0,height-Style.dp(getContext(),74))/3;
        drawerTop=Math.min(keyboardInset>0?edge:normalTop,
                Math.max(0,available-Style.dp(getContext(),300)));
        for(int i=0;i<getChildCount();i++){
            int childWidth=i==2?Math.min(Style.dp(getContext(),240),Math.round(width*.56f)):width;
            int bottom=i==1?homeBottom:i==2?drawerBottom+drawerTop:0;
            // Search owns this keyboard through its closing transition. Hidden
            // provider pages keep their natural size; native widget editors still resize.
            int childHeight=height+(drawerKeyboard&&i<2?keyboardInset:0);
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(childWidth,MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(Math.max(1,childHeight-bottom),MeasureSpec.EXACTLY));
        }
    }
    @Override protected void onLayout(boolean ch,int l,int t,int r,int b){int w=r-l;for(int i=0;i<getChildCount();i++){View child=getChildAt(i);int left=(i==3?1:i)*w;int top=i==2?drawerTop:0;child.layout(left,top,left+child.getMeasuredWidth(),top+child.getMeasuredHeight());}if(lastWidth!=w){lastWidth=w;scroller.abortAnimation();scrollTo(page*w,0);}transforms();}
    private boolean widgetAt(View v,float x,float y){if(v instanceof android.widget.SeekBar||v instanceof android.widget.HorizontalScrollView||v.canScrollHorizontally(1)||v.canScrollHorizontally(-1))return true;if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;for(int i=g.getChildCount()-1;i>=0;i--){int index=g==this?getChildDrawingOrder(g.getChildCount(),i):i;View child=g.getChildAt(index);float cx=x+g.getScrollX()-child.getX(),cy=y+g.getScrollY()-child.getY();if(child.getVisibility()==VISIBLE&&cx>=0&&cy>=0&&cx<child.getWidth()&&cy<child.getHeight()){boolean owns=widgetAt(child,cx,cy);if(owns||child.isClickable())return owns;}}}return false;}
    private void down(MotionEvent e){downX=e.getX();downY=e.getY();origin=getScrollX();firstGesturePage=-1;dragging=false;blocked=widgetAt(this,downX,downY);outside=drawerProgress()>0&&(downX<getWidth()-drawerWidth()*drawerProgress()||downY<getChildAt(2).getTop()||downY>=getChildAt(2).getBottom());scroller.abortAnimation();if(velocity!=null)velocity.recycle();velocity=VelocityTracker.obtain();velocity.addMovement(e);}
    private void beginSwipe(float dx){
        if(!dragging){
            // Even when catching a settling page, one touch owns just the visible pair.
            firstGesturePage=origin<getWidth() || (origin==getWidth() && dx>0) ? 0 : 1;
            dragging=true;
        }
    }
    private int swipeScroll(float position){
        int width=getWidth();
        return Math.max(firstGesturePage*width,Math.min((firstGesturePage+1)*width,Math.round(logical(position))));
    }
    @Override public boolean onInterceptTouchEvent(MotionEvent e){if(e.getActionMasked()==MotionEvent.ACTION_DOWN){down(e);return outside;}if(e.getActionMasked()==MotionEvent.ACTION_MOVE&&!blocked){float dx=e.getX()-downX,dy=e.getY()-downY;if(Math.abs(dy)>slop&&Math.abs(dy)>Math.abs(dx)){blocked=true;return false;}if(Math.abs(dx)>slop&&Math.abs(dx)>Math.abs(dy)*1.4f){beginSwipe(dx);return true;}}return dragging;}
    @Override public boolean onTouchEvent(MotionEvent e){int action=e.getActionMasked();if(action==MotionEvent.ACTION_DOWN){down(e);return true;}if(velocity!=null)velocity.addMovement(e);
        if(action==MotionEvent.ACTION_MOVE){float dx=e.getX()-downX,dy=e.getY()-downY;if(!dragging&&Math.abs(dy)>slop&&Math.abs(dy)>Math.abs(dx))blocked=true;if(!blocked&&(dragging||Math.abs(dx)>slop&&Math.abs(dx)>Math.abs(dy)*1.4f)){beginSwipe(dx);scrollTo(swipeScroll(physical(origin)-dx),0);}return true;}
        if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){int next=page;if(action==MotionEvent.ACTION_UP){if(dragging){float vx=0;if(velocity!=null){velocity.computeCurrentVelocity(1000);vx=velocity.getXVelocity();}int projected=swipeScroll(physical(getScrollX())-vx*.16f);next=Math.round(projected/(float)Math.max(1,getWidth()));}else if(outside)next=1;}dragging=false;if(velocity!=null){velocity.recycle();velocity=null;}show(next,true);performClick();return true;}return true;}
    @Override public boolean performClick(){return super.performClick();}
    @Override public void computeScroll(){if(scroller.computeScrollOffset()){scrollTo(scroller.getCurrX(),0);postInvalidateOnAnimation();}}
    @Override protected void onDetachedFromWindow(){scroller.abortAnimation();if(velocity!=null){velocity.recycle();velocity=null;}super.onDetachedFromWindow();}
}
