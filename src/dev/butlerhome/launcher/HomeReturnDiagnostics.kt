package dev.butlerhome.launcher

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.Window.OnFrameMetricsAvailableListener
import android.widget.ImageView
import java.io.PrintWriter
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.function.IntSupplier
import kotlin.concurrent.Volatile
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Bounded, local-only return metadata. Never captures display pixels or app contents. */
internal class HomeReturnDiagnostics(private val activity: Activity, began: Long, wall: Long) {
    private val main = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var dock: View? = null
    private var icons: ViewGroup? = null
    private var selectedCount: IntSupplier? = null
    private var current: Session
    private var stopped = false
    private var paused = false
    private var leftWindow = false
    private var userLeaving = false
    private var windowFocused = false
    private var metricsAttached = false
    private val metrics =
        OnFrameMetricsAvailableListener { window: Window?, frame: FrameMetrics, dropped: Int ->
            onMetrics(frame, dropped)
        }

    init {
        current = Session("cold_activity", began, wall)
    }

    fun attach(root: View, dock: View?, icons: ViewGroup?, selectedCount: IntSupplier?) {
        this.root = root
        this.dock = dock
        this.icons = icons
        this.selectedCount = selectedCount
        root.viewTreeObserver.addOnPreDrawListener {
            onPreDraw()
            true
        }
    }

    fun enter(event: String): Long {
        val now = SystemClock.elapsedRealtimeNanos()
        if (event == "start" || event == "resume" || event == "intent") {
            // ColorOS can deliver intent + pause/resume twice for one HOME input.
            // A real STOP is a strong boundary, including very rapid returns.
            if (stopped || leftWindow || userLeaving) {
                current = Session("warm_return", now, System.currentTimeMillis())
            }
            stopped = false
            paused = false
            leftWindow = false
            userLeaving = false
            if (!current.closed && !metricsAttached) {
                activity.window.addOnFrameMetricsAvailableListener(metrics, main)
                metricsAttached = true
            }
        }
        return now
    }

    fun leave(event: String, began: Long) {
        val session = current
        val now = SystemClock.elapsedRealtimeNanos()
        if (
            session.events.size < MAX_EVENTS &&
                (now - session.anchorNs < EVENT_NS || event == "stop")
        ) {
            session.events.add(Event(event, began, now))
        }
        if (event == "pause") {
            paused = true
            if (!windowFocused && session.hadFocus) leftWindow = true
        }
        if (event == "stop") {
            stopped = true
            session.closed = true
            if (root != null) session.last = State(root!!, dock!!, icons!!, selectedCount!!.asInt)
            detachMetrics()
            flush(session, true)
        } else if (now - session.anchorNs < EVENT_NS && session.firstCommitNs > 0) {
            flush(session, false)
        }
    }

    fun leaving() {
        userLeaving = true
    }

    fun focus(focused: Boolean, began: Long) {
        windowFocused = focused
        if (focused) current.hadFocus = true else if (paused || userLeaving) leftWindow = true
        leave(if (focused) "focus_gained" else "focus_lost", began)
    }

    fun destroy() {
        detachMetrics()
    }

    private fun detachMetrics() {
        if (metricsAttached) {
            activity.window.removeOnFrameMetricsAvailableListener(metrics)
            metricsAttached = false
        }
    }

    private fun capturing(session: Session): Boolean {
        if (session.closed) return false
        if (
            SystemClock.elapsedRealtimeNanos() - session.anchorNs > CAPTURE_NS ||
                session.draws >= MAX_DRAWS
        ) {
            session.closed = true
            detachMetrics()
            flush(session, false)
            return false
        }
        return true
    }

    private fun onPreDraw() {
        val session = current
        if (root == null || !capturing(session)) return
        val now = SystemClock.elapsedRealtimeNanos()
        session.draws++
        val state = State(root!!, dock!!, icons!!, selectedCount!!.asInt)
        session.last = state
        if (session.initial == null) session.initial = state
        if (session.firstDrawNs == 0L) {
            session.firstDrawNs = now
            registerCommit(session, false)
        }
        if (state.ready) {
            session.readyDraws++
            if (session.firstReadyNs == 0L) {
                session.firstReadyNs = now
                session.ready = state
                registerCommit(session, true)
            }
        } else if (session.readyDraws > 0) {
            session.notReadyAfterReady++
        }
    }

    private fun registerCommit(session: Session, ready: Boolean) {
        if (!root!!.isHardwareAccelerated) {
            session.commitStatus = "unavailable_software_rendering"
            main.post { flush(session, false) }
            return
        }
        session.commitStatus = "hardware_submission_not_presentation"
        root!!.viewTreeObserver.registerFrameCommitCallback {
            val at = SystemClock.elapsedRealtimeNanos()
            main.post {
                if (ready && session.readyCommitNs == 0L) {
                    session.readyCommitNs = at
                    session.readyDurableRequested = true
                }
                if (!ready && session.firstCommitNs == 0L) {
                    session.firstCommitNs = at
                    session.firstDurableRequested = true
                }
                flush(session, false)
            }
        }
    }

    private fun onMetrics(frame: FrameMetrics, dropped: Int) {
        val session = current
        if (!capturing(session) || session.metricFrames >= MAX_DRAWS) return
        val intended = frame.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
        val now = System.nanoTime()
        val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
        // Reject unavailable/stale OEM values rather than inventing a presented time.
        if (
            intended < session.uptimeNs - 50000000L ||
                intended > now + 50000000L ||
                total < 0 ||
                total > 10000000000L
        ) {
            session.invalidMetrics++
            return
        }
        session.metricFrames++
        session.droppedReports += dropped
        session.totalNs += total
        session.maxTotalNs = max(session.maxTotalNs.toDouble(), total.toDouble()).toLong()
        session.maxLayoutNs =
            max(
                    session.maxLayoutNs.toDouble(),
                    frame.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION).toDouble(),
                )
                .toLong()
        session.maxDrawNs =
            max(
                    session.maxDrawNs.toDouble(),
                    frame.getMetric(FrameMetrics.DRAW_DURATION).toDouble(),
                )
                .toLong()
        session.maxSwapNs =
            max(
                    session.maxSwapNs.toDouble(),
                    frame.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION).toDouble(),
                )
                .toLong()
        if (Build.VERSION.SDK_INT >= 31) {
            session.maxGpuNs =
                max(
                        session.maxGpuNs.toDouble(),
                        frame.getMetric(FrameMetrics.GPU_DURATION).toDouble(),
                    )
                    .toLong()
        }
        if (Build.VERSION.SDK_INT >= 36) {
            val id = frame.getMetric(FrameMetrics.FRAME_TIMELINE_VSYNC_ID)
            if (id >= 0) session.lastVsyncId = id
        }
        if (session.metricFrames == 8 || session.metricFrames == MAX_DRAWS) flush(session, false)
    }

    private fun flush(session: Session, last: Boolean) {
        session.finalRequested = session.finalRequested or last
        // No serialization/logging/disk work is placed in the pre-draw path.
        if (
            session.flushQueued ||
                (!last && session.firstCommitNs == 0L && session.commitStatus == "pending")
        ) {
            return
        }
        if (
            !last &&
                !session.readyDurableRequested &&
                !session.firstDurableRequested &&
                session.flushes >= 5
        ) {
            return
        }
        session.flushQueued = true
        main.post {
            session.flushQueued = false
            val finalWrite = session.finalRequested
            val readyWrite = session.readyDurableRequested || session.firstDurableRequested
            session.finalRequested = false
            session.readyDurableRequested = false
            session.firstDurableRequested = false
            if (session.flushes >= 6 && !finalWrite && !readyWrite) return@post
            session.flushes++
            val record = session.json().toString()
            Store.initialize(activity.applicationContext)
            Store.save(session.id, record, finalWrite || readyWrite || session.flushes == 1)
            if (!session.logged || finalWrite && !session.loggedFinal) {
                session.logged = true
                session.loggedFinal = session.loggedFinal or finalWrite
                // One initial and one final compact log entry per return at most.
                val summary = session.summary().toString()
                Store.log(summary)
            }
        }
    }

    fun dump(out: PrintWriter) {
        out.println("BUTLER_HOME_RETURN_DIAGNOSTICS_BEGIN")
        out.println(
            "schema=1 ring_limit=24 app_state_and_submission_only actual_presentation=unavailable"
        )
        out.println(Store.records)
        out.println("BUTLER_HOME_RETURN_DIAGNOSTICS_END")
    }

    private class Event(val name: String, val begin: Long, val end: Long)

    private class State(root: View, dock: View, icons: ViewGroup, val selected: Int) {
        val visibility: Int = dock.visibility
        val windowVisibility: Int = root.windowVisibility
        val slots: Int
        val readyIcons: Int
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        val alpha: Float = dock.alpha
        val attached: Boolean = dock.isAttachedToWindow
        val globalVisible: Boolean
        val focused: Boolean = root.hasWindowFocus()
        val ready: Boolean

        init {
            val visible = Rect()
            globalVisible = dock.getGlobalVisibleRect(visible)
            left = visible.left
            top = visible.top
            right = visible.right
            bottom = visible.bottom
            var count = 0
            var loaded = 0
            for (i in 0..<icons.childCount) {
                val item = icons.getChildAt(i) as? ViewGroup ?: continue
                val group = item
                for (j in 0..<group.childCount) {
                    if (group.getChildAt(j) is ImageView) {
                        count++
                        val image = group.getChildAt(j) as ImageView
                        if (image.drawable != null && image.width > 0 && image.height > 0) loaded++
                    }
                }
            }
            slots = count
            readyIcons = loaded
            ready =
                selected > 0 &&
                    slots > 0 &&
                    readyIcons == slots &&
                    attached &&
                    visibility == View.VISIBLE &&
                    windowVisibility == View.VISIBLE &&
                    alpha > 0 &&
                    globalVisible &&
                    right > left &&
                    bottom > top
        }

        fun json(): JSONObject {
            val json = JSONObject()
            put(json, "visibility", visibility)
            put(json, "windowVisibility", windowVisibility)
            put(json, "alpha", alpha)
            put(json, "attached", attached)
            put(json, "focused", focused)
            put(json, "globalVisible", globalVisible)
            put(json, "rect", JSONArray().put(left).put(top).put(right).put(bottom))
            put(json, "selectedIcons", selected)
            put(json, "iconSlots", slots)
            put(json, "readyIcons", readyIcons)
            put(json, "appStateReady", ready)
            return json
        }
    }

    private class Session(val kind: String, val anchorNs: Long, val wallMs: Long) {
        val id: String
        val uptimeNs: Long
        val events: ArrayList<Event> = ArrayList()
        var firstDrawNs: Long = 0
        var firstReadyNs: Long = 0
        var firstCommitNs: Long = 0
        var readyCommitNs: Long = 0
        var totalNs: Long = 0
        var maxTotalNs: Long = 0
        var maxLayoutNs: Long = -1
        var maxDrawNs: Long = -1
        var maxSwapNs: Long = -1
        var maxGpuNs: Long = -1
        var lastVsyncId: Long = -1
        var draws: Int = 0
        var readyDraws: Int = 0
        var notReadyAfterReady: Int = 0
        var metricFrames: Int = 0
        var invalidMetrics: Int = 0
        var droppedReports: Int = 0
        var flushes: Int = 0
        var closed: Boolean = false
        var flushQueued: Boolean = false
        var finalRequested: Boolean = false
        var logged: Boolean = false
        var loggedFinal: Boolean = false
        var hadFocus: Boolean = false
        var readyDurableRequested: Boolean = false
        var firstDurableRequested: Boolean = false
        var commitStatus: String = "pending"
        var initial: State? = null
        var ready: State? = null
        var last: State? = null

        init {
            // Align the uptime clock with the elapsed-realtime origin; no device ID.
            val elapsedNow = SystemClock.elapsedRealtimeNanos()
            uptimeNs = System.nanoTime() - (elapsedNow - anchorNs)
            id = anchorNs.toString(36) + "-" + IDS.incrementAndGet()
        }

        fun summary(): JSONObject {
            val json = JSONObject()
            put(json, "id", id)
            put(json, "kind", kind)
            put(json, "wallAnchorMs", wallMs)
            put(json, "elapsedAnchorNs", anchorNs)
            put(json, "uptimeAnchorNs", uptimeNs)
            put(json, "firstPreDrawMs", relative(firstDrawNs))
            put(json, "dockReadyPreDrawMs", relative(firstReadyNs))
            put(json, "firstSubmissionMs", relative(firstCommitNs))
            put(json, "dockReadySubmissionMs", relative(readyCommitNs))
            put(json, "commitStatus", commitStatus)
            put(json, "actualPresentation", "unavailable")
            put(json, "draws", draws)
            if (last != null) put(json, "dock", last!!.json())
            return json
        }

        fun json(): JSONObject {
            val json = summary()
            put(json, "api", Build.VERSION.SDK_INT)
            put(json, "closed", closed)
            put(json, "readyDraws", readyDraws)
            put(json, "notReadyDrawsAfterReady", notReadyAfterReady)
            put(json, "initialDock", if (initial == null) JSONObject.NULL else initial!!.json())
            put(json, "firstReadyDock", if (ready == null) JSONObject.NULL else ready!!.json())
            val stages = JSONArray()
            for (event in events) {
                val stage = JSONObject()
                put(stage, "event", event.name)
                put(stage, "atMs", (event.begin - anchorNs) / 1e6)
                put(stage, "durationMs", (event.end - event.begin) / 1e6)
                stages.put(stage)
            }
            put(json, "lifecycle", stages)
            val frame = JSONObject()
            put(frame, "source", "Window.FrameMetrics; not compositor presentation")
            put(frame, "count", metricFrames)
            put(frame, "invalidOrUnavailable", invalidMetrics)
            put(frame, "droppedReports", droppedReports)
            put(
                frame,
                "meanTotalMs",
                if (metricFrames == 0) JSONObject.NULL else totalNs / 1e6 / metricFrames,
            )
            put(frame, "maxTotalMs", maxTotalNs / 1e6)
            put(frame, "maxLayoutMs", metricValue(maxLayoutNs))
            put(frame, "maxDrawMs", metricValue(maxDrawNs))
            put(frame, "maxSwapMs", metricValue(maxSwapNs))
            put(frame, "maxGpuMs", metricValue(maxGpuNs))
            put(
                frame,
                "lastFrameTimelineVsyncId",
                if (lastVsyncId < 0) JSONObject.NULL else lastVsyncId,
            )
            put(json, "frameMetrics", frame)
            return json
        }

        fun relative(at: Long): Any {
            return if (at == 0L) JSONObject.NULL else (at - anchorNs) / 1e6
        }
    }

    private object Store {
        private val IO: ExecutorService = Executors.newSingleThreadExecutor()
        private var prefs: SharedPreferences? = null
        private var initialized = false

        @Volatile var records: String = "[]"

        @Synchronized
        fun initialize(context: Context) {
            if (initialized) return
            initialized = true
            IO.execute {
                try {
                    val preferences = context.getSharedPreferences("home_return_diagnostics", 0)
                    prefs = preferences
                    records = trim(JSONArray(preferences.getString("returns", "[]"))).toString()
                } catch (unavailable: Exception) {
                    records = "[]"
                    Log.w(TAG, "diagnostic_store_unavailable")
                }
            }
        }

        fun trim(all: JSONArray): JSONArray {
            val bounded = JSONArray()
            val start = max(0.0, (all.length() - MAX_RETURNS).toDouble()).toInt()
            for (i in start..<all.length()) {
                bounded.put(all.opt(i))
            }
            return bounded
        }

        fun save(id: String, record: String, durable: Boolean) {
            IO.execute {
                try {
                    val old = JSONArray(records)
                    val next = JSONArray()
                    val updated = JSONObject(record)
                    var replaced = false
                    for (i in 0..<old.length()) {
                        val value = old.optJSONObject(i) ?: continue
                        if (id == value.optString("id")) {
                            next.put(updated)
                            replaced = true
                        } else {
                            next.put(value)
                        }
                    }
                    if (!replaced) next.put(updated)
                    records = trim(next).toString()
                    // First submission, first ready submission and final stop only.
                    if (durable && prefs != null) {
                        prefs!!.edit().putString("returns", records).commit()
                    }
                } catch (unavailable: Exception) {
                    Log.w(TAG, "diagnostic_store_unavailable")
                }
            }
        }

        fun log(summary: String?) {
            IO.execute { Log.i(TAG, summary!!) }
        }
    }

    companion object {
        const val TAG: String = "ButlerHomeReturn"
        const val DUMP_ARGUMENT: String = "--butler-return-diagnostics"
        const val MAX_RETURNS: Int = 24
        const val MAX_DRAWS: Int = 600
        const val MAX_EVENTS: Int = 24
        private const val CAPTURE_NS = 6000000000L
        private const val EVENT_NS = 10000000000L
        private val IDS = AtomicLong()

        private fun metricValue(ns: Long): Any {
            return if (ns < 0) JSONObject.NULL else ns / 1e6
        }

        private fun put(json: JSONObject, key: String, value: Any) {
            try {
                json.put(key, value)
            } catch (impossible: JSONException) {
                throw IllegalStateException(impossible)
            }
        }
    }
}
