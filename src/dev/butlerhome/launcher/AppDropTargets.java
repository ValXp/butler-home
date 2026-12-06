package dev.butlerhome.launcher;

import android.graphics.drawable.StateListDrawable;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Replaces the edit toolbar for the lifetime of a local app drag. */
final class AppDropTargets extends LinearLayout {
    private final HomeActivity home;
    private HomeActivity.DragItem active;

    AppDropTargets(HomeActivity home) {
        super(home);
        this.home = home;
        setVisibility(GONE);
        addTarget("Hide", R.drawable.ic_hide, false);
        addTarget("Uninstall", R.drawable.ic_uninstall, true);
    }

    private void addTarget(String label, int icon, boolean uninstall) {
        LinearLayout target = Style.row(home);
        target.setGravity(Gravity.CENTER);
        target.setContentDescription(label);
        target.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{android.R.attr.state_activated},
                Style.shape(home, uninstall ? 0xff863c41 : 0xff355f83, 28));
        background.addState(new int[0], home.glass.surface(28, LiquidGlass.CONTROL));
        target.setBackground(background);
        ImageView glyph = new ImageView(home);
        glyph.setImageResource(icon);
        target.addView(glyph, new LayoutParams(Style.dp(home, 23), Style.dp(home, 23)));
        TextView text = Style.title(home, label, 16);
        text.setPadding(Style.dp(home, 8), 0, 0, 0);
        target.addView(text);
        target.setOnDragListener((view, event) -> {
            if (active == null || event.getLocalState() != active) return false;
            switch (event.getAction()) {
                case DragEvent.ACTION_DRAG_ENTERED:
                    target.setActivated(true);
                    break;
                case DragEvent.ACTION_DRAG_EXITED:
                    target.setActivated(false);
                    break;
                case DragEvent.ACTION_DROP:
                    target.setActivated(false);
                    home.dropApp(active, uninstall);
                    break;
                case DragEvent.ACTION_DRAG_ENDED:
                    finish();
                    break;
            }
            return true;
        });
        LayoutParams at = new LayoutParams(0, -1, 1);
        if (getChildCount() > 0) at.leftMargin = Style.dp(home, 8);
        addView(target, at);
    }

    void show(HomeActivity.DragItem item) {
        active = item;
        setVisibility(VISIBLE);
        home.syncEditBar();
    }

    void finish() {
        if (active == null) return;
        active = null;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setActivated(false);
        setVisibility(GONE);
        home.syncEditBar();
    }
}
