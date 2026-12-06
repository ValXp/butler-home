package dev.butlerhome.launcher;
import android.content.*;
import android.graphics.*;
import android.view.*;

/** One continuous scrub target; MOVE updates the currently selected letter. */
final class AlphabetRail extends View {
    static final String LETTERS="#ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private int selected=-1;
    interface Scrub { int position(int slot,float coordinate,float y,boolean tap); }
    static final String[] LABELS=new String[LETTERS.length()];
    static {for(int i=0;i<LABELS.length;i++)LABELS[i]=LETTERS.substring(i,i+1);}
    private final Scrub jump;
    private int downSlot;
    private float downY;
    private boolean dragging;
    private final int touchSlop;
    final Runnable release;
    Runnable cancel=()->{};
    AlphabetRail(Context c,Scrub action,Runnable up){super(c);touchSlop=ViewConfiguration.get(c).getScaledTouchSlop();jump=action;release=up;setContentDescription("Alphabet, tap a letter or slide to scroll");setFocusable(true);}
    @Override protected void onDraw(Canvas canvas){
        float slot=getHeight()/(float)LETTERS.length();
        float density=getResources().getDisplayMetrics().density;
        float x=getWidth()-Style.dp(getContext(),46);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Math.min(Style.dp(getContext(),10),slot*.9f));
        paint.setShadowLayer(density,0,density*.5f,0xd9000000);
        float baseline=slot*.5f-(paint.ascent()+paint.descent())*.5f;
        for(int i=0;i<LETTERS.length();i++){
            paint.setColor(i==selected?Color.WHITE:0xffe3e5eb);
            canvas.drawText(LETTERS,i,i+1,x,baseline+i*slot,paint);
        }
    }
    private void select(int index){
        if(selected!=index){selected=index;invalidate();}
    }
    private void drag(float y){
        float coordinate=y*LETTERS.length()/Math.max(1,getHeight())-.5f;
        select(jump.position(downSlot,coordinate,y,false));
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        float y=e.getY();
        switch(e.getActionMasked()){
        case MotionEvent.ACTION_DOWN:
            getParent().requestDisallowInterceptTouchEvent(true);
            downY=y;
            downSlot=Math.max(0,Math.min(LETTERS.length()-1,(int)(y*LETTERS.length()/Math.max(1,getHeight()))));
            dragging=false;
            select(downSlot);
            return true;
        case MotionEvent.ACTION_MOVE:
            if(Math.abs(y-downY)>touchSlop)dragging=true;
            if(dragging)drag(y);
            return true;
        case MotionEvent.ACTION_UP:
            if(dragging || Math.abs(y-downY)>touchSlop)drag(y);
            else {jump.position(downSlot,downSlot,downY,true);performClick();}
            release.run();
            break;
        case MotionEvent.ACTION_CANCEL:
            cancel.run();
            break;
        default:return true;
        }
        getParent().requestDisallowInterceptTouchEvent(false);
        select(-1);
        return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}
}
