package dev.butlerhome.launcher

import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import kotlin.math.ceil

/** Translates a provider's published defaults into launcher grid cells. */
internal object WidgetSizing {
    @JvmStatic
    fun preferred(activity: HomeActivity, info: AppWidgetProviderInfo): IntArray {
        val resources = activity.resources
        val density = resources.displayMetrics.density
        val cell = (resources.configuration.screenWidthDp / 4f).coerceAtLeast(1f)
        val columns =
            if (Build.VERSION.SDK_INT >= 31 && info.targetCellWidth > 0) {
                info.targetCellWidth
            } else {
                ceil(info.minWidth / density / cell).toInt()
            }
        val rows =
            if (Build.VERSION.SDK_INT >= 31 && info.targetCellHeight > 0) {
                info.targetCellHeight
            } else {
                ceil(info.minHeight / density / cell).toInt()
            }
        return intArrayOf(
            columns.coerceIn(1, HomeStore.COLS),
            rows.coerceIn(1, HomeStore.HOME_ROWS),
        )
    }

    @JvmStatic
    fun fitSelected(activity: HomeActivity, stack: HomeStore.Stack): Boolean {
        if (!stack.autoSize || stack.ids.isEmpty()) return true
        val widgetId = stack.ids[Math.floorMod(stack.selected, stack.ids.size)]
        val info = activity.widgets.manager.getAppWidgetInfo(widgetId) ?: return true
        val (width, height) = preferred(activity, info)
        return fit(activity, stack, width, height)
    }

    @JvmStatic
    fun fit(activity: HomeActivity, stack: HomeStore.Stack, width: Int, height: Int): Boolean {
        val store = activity.store
        var x = stack.x
        var y = stack.y
        if (!store.vacant(stack, stack.page, x, y, width, height)) {
            val free = store.findFree(stack, stack.page, width, height) ?: return false
            x = free[0]
            y = free[1]
        }
        if (stack.x != x || stack.y != y || stack.w != width || stack.h != height) {
            stack.x = x
            stack.y = y
            stack.w = width
            stack.h = height
            store.save()
        }
        return true
    }
}
