package dev.butlerhome.launcher;

import android.appwidget.AppWidgetManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executor;

/** Notify every bound provider on the widget page through the platform host options. */
final class WidgetPageEntry {
    static final String PAGE_ENTRY = Companion.PACKAGE + ".widgetPageEntry";

    private final AppWidgetManager manager;
    private final Executor worker;
    private final Set<Integer> signaled = new HashSet<>();
    private volatile long activeEntry;
    private long lastEntry;

    WidgetPageEntry(AppWidgetManager manager, Executor worker) {
        this.manager = manager;
        this.worker = worker;
    }

    void sync(boolean showing, boolean focused, List<HomeStore.Stack> stacks) {
        if (!showing) {
            activeEntry = 0;
            signaled.clear();
            return;
        }
        if (!focused) return;
        if (activeEntry == 0) {
            lastEntry = Math.max(SystemClock.elapsedRealtime(), lastEntry + 1);
            activeEntry = lastEntry;
        }

        List<Integer> targets = new ArrayList<>();
        for (HomeStore.Stack stack : stacks) {
            if (stack.page != 0) continue;
            for (int id : stack.ids) {
                if (id > AppWidgetManager.INVALID_APPWIDGET_ID && signaled.add(id)) targets.add(id);
            }
        }
        if (targets.isEmpty()) return;
        long entry = activeEntry;
        worker.execute(() -> {
            Bundle options = new Bundle();
            options.putLong(PAGE_ENTRY, entry);
            for (int id : targets) {
                if (activeEntry != entry) return;
                try {
                    // Android merges these extras and delivers the options callback itself.
                    manager.updateAppWidgetOptions(id, options);
                } catch (IllegalArgumentException | SecurityException unavailable) {
                    Log.d("ButlerHome", "Widget removed before page-entry dispatch");
                }
            }
        });
    }
}
