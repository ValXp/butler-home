package dev.butlerhome.launcher

import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executor

/** Signals a single page entry to each bound provider through its host options. */
internal class WidgetPageEntry(
    private val manager: AppWidgetManager,
    private val worker: Executor,
) {
    private val signaled = HashSet<Int>()
    @Volatile private var activeEntry = 0L
    private var lastEntry = 0L

    fun sync(showing: Boolean, focused: Boolean, stacks: List<HomeStore.Stack>) {
        if (!showing) {
            activeEntry = 0
            signaled.clear()
            return
        }
        if (!focused) return
        if (activeEntry == 0L) {
            lastEntry = maxOf(SystemClock.elapsedRealtime(), lastEntry + 1)
            activeEntry = lastEntry
        }
        val targets = ArrayList<Int>()
        for (stack in stacks) {
            if (stack.page != 0) continue
            for (id in stack.ids) {
                if (id > AppWidgetManager.INVALID_APPWIDGET_ID && signaled.add(id)) targets.add(id)
            }
        }
        if (targets.isEmpty()) return
        val entry = activeEntry
        worker.execute {
            val options = Bundle().apply { putLong(PAGE_ENTRY, entry) }
            for (id in targets) {
                if (activeEntry != entry) return@execute
                try {
                    manager.updateAppWidgetOptions(id, options)
                } catch (_: IllegalArgumentException) {
                    Log.d("ButlerHome", "Widget removed before page-entry dispatch")
                } catch (_: SecurityException) {
                    Log.d("ButlerHome", "Widget removed before page-entry dispatch")
                }
            }
        }
    }

    companion object {
        const val PAGE_ENTRY = CompanionConfig.PACKAGE + ".widgetPageEntry"
    }
}
