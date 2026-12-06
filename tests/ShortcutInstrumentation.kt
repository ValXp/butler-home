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

/** Real pointer holds and drops across the drawer, home, dock and folder panel. */
class ShortcutInstrumentation : Instrumentation() {
    private lateinit var launcher: HomeActivity

    override fun onCreate(arguments: Bundle?) = start()

    override fun onStart() {
        val result = runCatching { exercise() }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("result", result.exceptionOrNull()?.stackTraceToString() ?: "Passed") })
    }

    private fun exercise() {
        val settings = HomeSettings(targetContext)
        settings.preferences("wallpaper_rotation").edit().putInt("setupShownVersion", 6).commit()
        val home = startActivitySync(Intent(targetContext, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as HomeActivity
        launcher = home
        val store = home.store
        val decor = home.window.decorView
        fun nodes() = descendants(decor)
        fun at(view: View, x: Float = .5f, y: Float = .5f): Point {
            val xy = IntArray(2)
            view.getLocationOnScreen(xy)
            return Point(xy[0] + (view.width * x).toInt(), xy[1] + (view.height * y).toInt())
        }
        fun cell(x: Int, y: Int): Point {
            val g = home.homeGrid
            val p = at(g, 0f, 0f)
            return Point(p.x + ((x + .5f) * g.cellW()).toInt(), p.y + (g.topOf(y) + g.cellH() / 2).toInt())
        }
        fun dock() = nodes().filterIsInstance<android.widget.HorizontalScrollView>().first()
        fun slot(i: Int) = (dock().getChildAt(0) as ViewGroup).getChildAt(i)
        fun drawer(i: Int): Point {
            onMain { home.pages.show(2, false) }
            settle()
            val list = nodes().filterIsInstance<ListView>().first()
            repeat(80) {
                if (list.childCount > i) return at(list.getChildAt(i))
                SystemClock.sleep(100)
            }
            error("Drawer did not populate")
        }
        fun snap(name: String) {
            uiAutomation.waitForIdle(400, 5000)
            val bitmap = uiAutomation.takeScreenshot()
            java.io.File(targetContext.getExternalFilesDir(null), "$name.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        fun checkState(test: String, ok: Boolean) {
            check(ok) { "$test: dock=${store.dock}, home=${store.icons.map { it.component }}, folders=${store.folders.keys}" }
        }
        try {
            onMain {
                store.dock.clear(); store.folders.clear(); store.icons.clear(); store.stacks.clear()
                store.save(); home.renderLayout()
            }
            drag(drawer(0)) { cell(0, 0) }
            checkState("drawer to home", store.icons.size == 1)
            val a = store.icons.single().component
            onMain { home.setEditing(false) }
            drag(drawer(1)) { at(dock()) }
            checkState("drawer to empty dock", store.dock.size == 1)
            val b = store.dock.single()
            onMain { home.setEditing(false) }
            settle()
            drag(cell(0, 0)) { at(slot(0), .95f) }
            checkState("home to dock", store.icons.isEmpty() && store.dock == listOf(b, a))
            val width = dock().width
            drag(drawer(2), beforeRelease = {
                checkState("live insertion preview", dock().width > width && store.dock == listOf(b, a))
            }) { at(slot(1), .04f) }
            checkState("insert between", store.dock.size == 3 && store.dock.last() == a && dock().width > width)
            val c = store.dock[1]
            onMain { home.setEditing(false) }
            settle()
            drag(at(slot(2))) { at(slot(0), .05f) }
            checkState("dock reorder", store.dock == listOf(a,b,c))
            drag(at(slot(1))) { cell(1, 0) }
            checkState("dock to home", store.dock == listOf(a,c) && store.icons.single().component == b)
            drag(cell(1, 0)) { cell(2, 1) }
            checkState("home move", store.icons.single().x == 2 && store.icons.single().y == 1)
            drag(cell(2, 1)) { at(slot(1)) }
            checkState("dock folder", store.folders.size == 1 && store.icons.isEmpty())
            val folderKey = store.dock.last()
            checkState("folder order", store.folders.getValue(folderKey).members == listOf(c,b))
            onMain { slot(1).performClick() }
            settle()
            val title = nodes().first { it.contentDescription == "Folder name" } as android.widget.EditText
            onMain { title.requestFocus(); title.setText("Travel"); nodes().first { it.contentDescription == "Close folder" }.performClick() }
            settle()
            checkState("folder rename", store.folders.getValue(folderKey).name == "Travel")
            val doc = SettingsBackup.encode(settings.snapshot(), settings.installId()) { null }
            val decoded = SettingsBackup.decode(doc, settings.installId(), emptyMap())
            settings.replace(decoded)
            val restored = HomeStore(home)
            check(restored.dock == store.dock && restored.folders.getValue(folderKey).name == "Travel" &&
                restored.folders.getValue(folderKey).members == listOf(c,b))
            onMain { slot(1).performClick() }
            settle()
            snap("folder")
            val member = nodes().filter { it.contentDescription != null && it.isLongClickable }.last()
            drag(at(member)) { cell(1, 2) }
            checkState("extract and unwrap", store.folders.isEmpty() && store.dock == listOf(a,c) && store.icons.single().component == b)
            drag(at(slot(0))) { cell(1, 2) }
            checkState("home folder", store.folders.size == 1 && store.dock == listOf(c))
            drag(drawer(3)) { cell(1, 2) }
            checkState("add to folder", store.folders.values.single().members.size == 3)
            drag(drawer(4)) { at(slot(0), .04f) }
            val first = store.dock[0]
            drag(at(slot(0))) { at(slot(1)) }
            checkState("dock to dock folder", store.folders[store.dock.single()]?.members == listOf(c, first))
            snap("home-edit")
            onMain {
                nodes().first { it.contentDescription == "Remove app from home" }.performClick()
                nodes().first { it.contentDescription?.startsWith("Remove ") == true && it.contentDescription.endsWith(" from dock") }.performClick()
            }
            checkState("remove badges", store.dock.isEmpty() && store.icons.isEmpty() && store.folders.isEmpty())
            onMain { nodes().first { it.contentDescription == "Launcher settings" }.performClick() }
            settle()
            snap("settings")
        } finally { onMain { home.finish() } }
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
        if (view is ViewGroup)
            for (i in 0 until view.childCount) addAll(descendants(view.getChildAt(i)))
    }

    private fun drag(from: Point, beforeRelease: (() -> Unit)? = null, destination: () -> Point) {

        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Int, y: Int) {
            val event =
                MotionEvent.obtain(
                    down,
                    SystemClock.uptimeMillis(),
                    action,
                    x.toFloat(),
                    y.toFloat(),
                    0,
                )
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                check(uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
        send(MotionEvent.ACTION_DOWN, from.x, from.y)
        SystemClock.sleep(ViewConfiguration.getLongPressTimeout() + 350L)
        val deadline = SystemClock.uptimeMillis() + 5000
        do {
            settle()
            var ready = false
            onMain { ready = launcher.editing && launcher.pages.page == 1 && !launcher.pages.isLayoutRequested }
            if (ready) break
            check(SystemClock.uptimeMillis() < deadline) { "Hold did not enter home editing" }
        } while (true)
        settle()
        val to = destination()
        android.util.Log.i("ShortcutTest", "Dragging $from to $to")
        for (i in 1..12) {
            send(
                MotionEvent.ACTION_MOVE,
                from.x + (to.x - from.x) * i / 12,
                from.y + (to.y - from.y) * i / 12,
            )
            SystemClock.sleep(20)
        }
        if (beforeRelease != null) {
            SystemClock.sleep(400)
            settle()
            beforeRelease()
        }
        send(MotionEvent.ACTION_UP, to.x, to.y)
        uiAutomation.waitForIdle(100, 3000)
        settle()
    }
}
