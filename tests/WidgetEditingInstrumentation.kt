package dev.butlerhome.launcher

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Point
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.ListView
import android.widget.TextView

/** Exercises real widget bindings and pointer drags inside the isolated fixture package. */
class WidgetEditingInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) = start()

    override fun onStart() {
        val result = runCatching { exerciseEditor() }
        finish(
            if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply {
                putString("result", result.exceptionOrNull()?.stackTraceToString() ?: "Passed")
            }
        )
    }

    private fun exerciseEditor() {
        val settings = HomeSettings(targetContext)
        settings.preferences("wallpaper_rotation").edit().putInt("setupShownVersion", 6).commit()
        val home =
            startActivitySync(
                Intent(targetContext, HomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
                as HomeActivity
        val store = home.store
        val grid = home.widgetGrid
        val provider =
            home.widgets.manager.installedProviders.first {
                it.configure == null &&
                    it.widgetCategory and
                    android.appwidget.AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0
            }
        val ids = mutableListOf<Int>()
        try {
            onMain {
                store.stacks.clear()
                home.pages.show(0, false)
                home.setEditing(true)
            }
            settle()
            fun visibleViews() = WindowInspector.getGlobalWindowViews()
                .flatMap { descendants(it) }
                .filter { it.isShown }
            fun add() {
                onMain {
                    visibleViews().first { it.contentDescription == "Edit" }.performClick()
                }
                settle()
                onMain {
                    visibleViews().first { it.contentDescription == "Add Widget" }.performClick()
                }
                settle()
            }
            add()
            onMain {
                visibleViews()
                    .filterIsInstance<TextView>()
                    .first { it.text.toString().equals("Cancel", true) }
                    .performClick()
            }
            settle()
            check(store.stacks.isEmpty()) { "Canceling the picker left a tile" }
            repeat(3) { index ->
                add()
                onMain {
                    val list = visibleViews().filterIsInstance<ListView>().last()
                    val entry =
                        (0 until list.count).first {
                            (list.adapter.getItem(it) as WidgetPicker.Entry).provider?.provider ==
                                provider.provider
                        }
                    list.performItemClick(list.getChildAt(0), entry, list.adapter.getItemId(entry))
                }
                settle()
                check(store.stacks.size == index + 1)
                onMain {
                    val stack = store.stacks.last()
                    ids += stack.ids.single()
                    val size = WidgetSizing.preferred(home, provider)
                    check(stack.w == size[0] && stack.h == size[1])
                    stack.autoSize = false
                    stack.w = 2
                    stack.h = 2
                    stack.x = (index % 2) * 2
                    stack.y = (index / 2) * 2
                    store.save()
                    home.renderLayout()
                }
                settle()
            }
            check(store.stacks.size == 3 && ids.distinct().size == 3)
            fun tile(index: Int) = grid.findViewWithTag<ViewGroup>(store.stacks[index])
            fun middle(view: View): Point {
                val point = Point()
                val deadline = SystemClock.uptimeMillis() + 5000
                do {
                    onMain {
                        if (
                            view.isLaidOut &&
                            view.isAttachedToWindow &&
                            view.width > 0 &&
                            view.height > 0
                        ) {
                            val at = IntArray(2)
                            view.getLocationOnScreen(at)
                            point.set(at[0] + view.width / 2, at[1] + view.height / 2)
                        }
                    }
                    if (point.x > 0 && point.y > 0) return point
                    settle()
                } while (SystemClock.uptimeMillis() < deadline)
                error("Widget control was never laid out: ${view.contentDescription}")
            }
            val handle = tile(2).getChildAt(tile(2).childCount - 1)
            fun capture(name: String) {
                val bitmap = uiAutomation.takeScreenshot()
                java.io.File(
                    targetContext.getExternalFilesDir(null),
                    "$name.png"
                ).outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            check(tile(2).background == null)
            capture("widget-edit")
            onMain { handle.performClick() }
            settle()
            check(visibleViews().any { it.contentDescription == "Widget columns" })
            capture("widget-size")
            onMain {
                visibleViews().filterIsInstance<TextView>().first {
                    it.text.toString().equals("Cancel", true)
                }.performClick()
            }
            settle()
            val corner = middle(handle)
            drag(corner, Point(corner.x + grid.cellW().toInt(), corner.y), false)
            check(store.stacks[2].w == 3) { "Corner resize failed" }
            drag(middle(tile(0)), middle(tile(1)), true)
            check(store.stacks.size == 2 && store.stacks[0].ids == listOf(ids[1], ids[0])) {
                "Dragging two standalone widgets together failed"
            }
            drag(middle(tile(1)), middle(tile(0)), true)
            val stack = store.stacks.single()
            check(stack.ids == listOf(ids[1], ids[0], ids[2]))
            onMain { home.setEditing(false) }
            settle()
            capture("stack-idle")
            val center = middle(tile(0))
            val previous = stack.selected
            drag(center, Point(center.x, center.y - tile(0).height / 2), false)
            SystemClock.sleep(330)
            check(previous != stack.selected) { "Swipe did not change the selected widget" }
            capture("stack-dots")
            SystemClock.sleep(700)
            capture("stack-settled")
            drag(center, center, true)
            check(visibleViews().any { it.contentDescription == "Edit Stack" })
            capture("stack-menu")
            onMain {
                visibleViews().first { it.contentDescription == "Edit Home Screen" }.performClick()
            }
            settle()
            onMain { visibleViews().first { it.contentDescription == "Edit" }.performClick() }
            settle()
            check(
                listOf("Add Widget", "Customize", "Launcher Settings").all { name ->
                    visibleViews().any { it.contentDescription == name }
                }
            )
            uiAutomation.waitForIdle(350, 3000)
            capture("home-edit-menu")
            uiAutomation.performGlobalAction(
                android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK
            )
            settle()
            onMain { home.widgets.openMemberEditor(stack) }
            settle()
            val editor = tile(0)
            fun labels(v: View): List<View> =
                if (v.contentDescription?.startsWith("Show or drag") == true) {
                    listOf(v)
                } else if (v is ViewGroup) {
                    (0 until v.childCount).flatMap { labels(v.getChildAt(it)) }
                } else {
                    emptyList()
                }
            val members = labels(editor)
            drag(middle(members[0]), middle(members[1]), true)
            check(stack.ids.take(2) == listOf(ids[0], ids[1])) { "Member reorder failed" }
            val at = IntArray(2)
            grid.getLocationOnScreen(at)
            drag(
                middle(labels(tile(0))[0]),
                Point(at[0] + grid.cellW().toInt() / 2, at[1] + grid.topOf(3).toInt() + 10),
                true
            )
            check(store.stacks.size == 2 && store.stacks.last().ids == listOf(ids[0])) {
                "Member drag-out failed"
            }

            val providers = ids.associateWith { provider.provider.flattenToString() }
            val document =
                SettingsBackup.encode(settings.snapshot(), settings.installId(), providers::get)
            settings.replace(SettingsBackup.decode(document, settings.installId(), providers))
            val restored = HomeStore(home)
            check(restored.stacks.map { it.ids } == store.stacks.map { it.ids })
            check(
                SettingsBackup.encode(settings.snapshot(), settings.installId(), providers::get) ==
                    document
            )
        } finally {
            onMain {
                for (id in ids) {
                    home.widgets.host.deleteAppWidgetId(id)
                }
                home.finish()
            }
        }
    }

    private fun onMain(action: () -> Unit) {
        var result: Result<Unit>? = null
        runOnMainSync { result = runCatching(action) }
        checkNotNull(result).getOrThrow()
    }

    private fun settle() {
        // The editor animates continuously. Synchronize with two rendered frames.
        val ready = java.util.concurrent.CountDownLatch(1)
        onMain {
            val view = WindowInspector.getGlobalWindowViews().first()
            view.postOnAnimation { view.postOnAnimation { ready.countDown() } }
        }
        check(ready.await(5, java.util.concurrent.TimeUnit.SECONDS)) { "Editor did not draw" }
    }

    private fun descendants(view: View): List<View> = buildList {
        add(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                addAll(descendants(view.getChildAt(i)))
            }
        }
    }

    private fun drag(from: Point, to: Point, hold: Boolean) {
        android.util.Log.i("WidgetEditingTest", "Drag $from to $to, held=$hold")
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Int, y: Int) {
            val event =
                MotionEvent.obtain(
                    down,
                    SystemClock.uptimeMillis(),
                    action,
                    x.toFloat(),
                    y.toFloat(),
                    0
                )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                check(uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, from.x, from.y)
        if (hold) SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 200L)
        for (i in 1..12) {
            send(
                MotionEvent.ACTION_MOVE,
                from.x + (to.x - from.x) * i / 12,
                from.y + (to.y - from.y) * i / 12
            )
            SystemClock.sleep(20)
        }
        send(MotionEvent.ACTION_UP, to.x, to.y)
        settle()
    }
}
