package dev.butlerhome.launcher

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView

/** Dispatch real touch streams through the launcher hierarchy without opening a phone window. */
class WidgetScrollInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) = start()

    override fun onStart() {
        var failure: Throwable? = null
        runOnMainSync { failure = runCatching { exercisePage() }.exceptionOrNull() }
        finish(
            if (failure == null) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("result", failure?.stackTraceToString() ?: "Passed") }
        )
    }

    private fun exercisePage() {
        val context = targetContext
        val component = ComponentName(context, HomeActivity::class.java)
        val home = newActivity(
            HomeActivity::class.java, context, Binder(), context.applicationContext as Application,
            Intent().setComponent(component), context.packageManager.getActivityInfo(component, 0),
            "Widget scroll test", null, null, null
        ) as HomeActivity
        val store = HomeStore(home)
        home.glass = Glass(home)
        val panel = WidgetPanel(home, store)
        val pages = Pages(home)
        val grid = GridSurface(home, 0)
        val scroll = GridSurface.WidgetScroll(home, grid)
        home.store = store
        home.widgets = panel
        home.widgetGrid = grid
        home.pages = pages
        pages.addView(scroll)
        repeat(2) { pages.addView(FrameLayout(home)) }
        val stack = HomeStore.Stack().apply {
            ids.add(-1)
            autoSize = false
        }
        val bottom = HomeStore.Stack().apply {
            y = 12
            ids.add(-2)
            autoSize = false
        }
        store.stacks.clear()
        store.icons.clear()
        store.stacks.addAll(listOf(stack, bottom))
        grid.render()
        pages.show(0, false)
        val width = 640
        val height = 800
        grid.viewport(height)
        fun layout() {
            pages.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            pages.layout(0, 0, width, height)
        }
        layout()
        val tile = grid.getChildAt(0) as FrameLayout
        val viewport = tile.getChildAt(0) as WidgetPanel.WidgetViewport
        viewport.removeAllViews()
        val touch = panel.StackTouch(home, stack, viewport)
        viewport.addView(touch)
        val static = View(home).apply { isClickable = true }
        touch.addView(static)
        layout()
        val x = width / 2f
        val y = tile.top + tile.height / 2f
        fun swipe(dx: Float, dy: Float) {
            val down = SystemClock.uptimeMillis()
            for (step in 0..10) {
                val action = when (step) {
                    0 -> MotionEvent.ACTION_DOWN
                    10 -> MotionEvent.ACTION_UP
                    else -> MotionEvent.ACTION_MOVE
                }
                val event = MotionEvent.obtain(
                    down,
                    down + 30L * step,
                    action,
                    x + dx * step / 10,
                    y + dy * step / 10,
                    0
                )
                try {
                    pages.dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
            }
        }
        swipe(0f, -y * .9f)
        check(scroll.scrollY > 0 && pages.page == 0) {
            "Drag on a static widget did not scroll its page"
        }
        scroll.scrollTo(0, grid.height)
        check(grid.getChildAt(1).bottom - scroll.scrollY <= height) { "Last widget is clipped" }

        // Use a fresh DOWN on an idle scroll view for each independent gesture.
        scroll.fling(0)
        scroll.scrollTo(0, 0)
        touch.removeAllViews()
        val list = ScrollView(home).apply {
            addView(View(home).apply { minimumHeight = height * 2 })
        }
        touch.addView(list)
        layout()
        check(list.canScrollVertically(1)) {
            "Provider setup has no overflow: height=${list.height}"
        }
        swipe(0f, -y * .9f)
        check(list.scrollY > 0 && scroll.scrollY == 0) {
            "Provider offset=${list.scrollY}, page offset=${scroll.scrollY}"
        }
        touch.removeAllViews()
        touch.addView(static)
        stack.ids.add(-3)
        layout()
        swipe(0f, -y * .9f)
        check((viewport.motion != null || stack.selected == 1) && scroll.scrollY == 0) {
            "Stack lost its swipe"
        }
        viewport.motion?.cancel()
        stack.ids.removeAt(1)
        swipe(-width * .48f, 0f)
        check(pages.page == 1) { "Horizontal swipe did not return home" }

        pages.show(0, false)
        home.glass = Glass(home)
        home.editing = true
        grid.render()
        layout()
        scroll.scrollTo(0, grid.height)
        check(grid.getChildAt(1).bottom - scroll.scrollY <= height - grid.cellH()) {
            "No drop space after the last widget"
        }
        val bottomTile = grid.getChildAt(1) as FrameLayout
        check(bottomTile.childCount > 1) { "Edit controls disappeared" }
    }
}
