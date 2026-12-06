package dev.butlerhome.launcher;
import android.animation.*;
import android.view.*;
import android.widget.FrameLayout;
/** One permanently attached scene layer: page/drawer clipping and dock share a frame.
 * No floating window, reparenting, independent surface transaction or window attach flash.
 */
final class GlassDock {
    private static final float RETURN_ALPHA=.65f;
    static final int MIN_TAP_TARGET_DP=48;
    static final int SIDE_MARGIN_DP=14;
    static final int DEFAULT_SIZE_PERCENT=130;
    static int height(android.content.Context c,int percent){
        int width=c.getResources().getConfiguration().screenWidthDp-2*SIDE_MARGIN_DP;
        int compact=Math.round(Math.max(MIN_TAP_TARGET_DP,Math.min(60,width*.135f)));
        return Math.round(compact*percent/100f);
    }
    private final HomeActivity activity;private final View content;
    private int lastHeight=-1,lastWidth=-1,corner;private boolean leaving,pending;private ValueAnimator entrance;
    private final int[] origin=new int[2];private int lastX=Integer.MIN_VALUE,lastY=Integer.MIN_VALUE;
    int entranceCount;
    GlassDock(HomeActivity a,View view,FrameLayout host){activity=a;content=view;
        content.setOutlineProvider(new ViewOutlineProvider(){public void getOutline(View v,android.graphics.Outline outline){outline.setRoundRect(0,0,v.getWidth(),v.getHeight(),Style.dp(a,corner));}});
        content.setClipToOutline(true);pending=a.store.prefs.getBoolean("dockReturnPending",false);if(pending)content.setAlpha(ValueAnimator.areAnimatorsEnabled()?RETURN_ALPHA:1);host.addView(content);
        host.getViewTreeObserver().addOnPreDrawListener(()->{if(pending&&content.getVisibility()==View.VISIBLE&&content.getWidth()>0)returned();return true;});
    }
    void leaving(){leaving=true;}
    void prepareReturn(){if(entrance==null&&activity.store.prefs.getBoolean("dockReturnPending",false)){pending=true;content.setAlpha(ValueAnimator.areAnimatorsEnabled()?RETURN_ALPHA:1);}}
    boolean interactive(){return !pending&&content.getVisibility()==View.VISIBLE&&content.getAlpha()>0;}
    void returned(){
        if(!pending)return;
        pending=false;leaving=false;activity.store.prefs.edit().putBoolean("dockReturnPending",false).apply();
        if(!ValueAnimator.areAnimatorsEnabled()){content.setAlpha(1);return;}
        if(entrance!=null)entrance.cancel();
        // Start on the first available draw, including while window focus is delayed.
        // The primed layer is already visible; content never waits at zero alpha.
        entrance=ValueAnimator.ofFloat(content.getAlpha(),1);ValueAnimator run=entrance;entranceCount++;
        run.setDuration(150);run.setInterpolator(new android.view.animation.PathInterpolator(.2f,.65f,.25f,1));
        run.addUpdateListener(a->content.setAlpha((float)a.getAnimatedValue()));
        run.addListener(new AnimatorListenerAdapter(){public void onAnimationEnd(Animator a){if(entrance==run){entrance=null;content.setAlpha(1);}}});run.start();
    }
    void position(boolean visible,int width,int height){
        if(pending)content.setAlpha(ValueAnimator.areAnimatorsEnabled()?RETURN_ALPHA:1);
        content.setVisibility(visible?View.VISIBLE:View.INVISIBLE);
        if(height!=lastHeight){
            corner=Math.round(height*.42f);
            content.setBackground(activity.glass.surface(corner,LiquidGlass.DOCK));
            content.invalidateOutline();
        }
        if(width!=lastWidth||height!=lastHeight){
            lastWidth=width;
            lastHeight=height;
            FrameLayout.LayoutParams at=new FrameLayout.LayoutParams(width,Style.dp(activity,height),Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            at.bottomMargin=Style.dp(activity,8);
            content.setLayoutParams(at);
        }
        // Translation can otherwise reuse a recorded shader with its previous screen origin.
        // Page input/settling drives this invalidation; there is no idle animation loop.
        if(visible&&content.getBackground()!=null){
            content.getLocationOnScreen(origin);
            if(origin[0]!=lastX||origin[1]!=lastY){
                lastX=origin[0];lastY=origin[1];content.getBackground().invalidateSelf();
            }
        }
    }
    void hide(){
        content.setVisibility(View.INVISIBLE);
        if(entrance!=null){ValueAnimator run=entrance;entrance=null;run.cancel();}
        pending=pending||leaving;leaving=false;activity.store.prefs.edit().putBoolean("dockReturnPending",pending).apply();
        content.setAlpha(pending&&ValueAnimator.areAnimatorsEnabled()?RETURN_ALPHA:1);
    }
}
