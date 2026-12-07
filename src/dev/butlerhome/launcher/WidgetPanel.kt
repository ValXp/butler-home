package dev.butlerhome.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.animation.ValueAnimator.AnimatorUpdateListener
import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.SizeF
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.View.OnLayoutChangeListener
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.Animation
import android.view.animation.PathInterpolator
import android.view.animation.RotateAnimation
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Platform widget host. Chrome belongs only to edit mode, never the normal tile. */
internal class WidgetPanel(@JvmField val activity: HomeActivity, @JvmField val store: HomeStore) {
    @JvmField val host: AppWidgetHost

    @JvmField val manager: AppWidgetManager = AppWidgetManager.getInstance(activity)
    private val motions = ArrayList<StackMotion>()
    private var listening = false
    private var dialog: AlertDialog? = null
    private var afterDismiss: Runnable? = null

    init {
        host = AppWidgetHost(activity, HOST)
    }

    fun start() {
        try {
            host.startListening()
            listening = true
        } catch (e: Exception) {
            error("Couldn't connect widgets", e)
        }
    }

    fun stop() {
        for (motion in ArrayList(motions)) {
            motion.cancel()
        }
        if (listening) {
            host.stopListening()
            listening = false
        }
    }

    fun destroy() {
        afterDismiss = null
        dialog?.dismiss()
    }

    fun render() {
        activity.renderLayout()
    }

    private fun error(text: String, e: Exception) {
        Style.toast(activity, text)
        Log.e("ButlerHome", text, e)
    }

    private fun show(next: AlertDialog) {
        if (dialog != null) return
        dialog = next
        next.setOnDismissListener { d: DialogInterface? ->
            if (dialog === next) dialog = null
            val run = afterDismiss
            afterDismiss = null
            if (run != null) activity.homeGrid.post(run)
        }
        next.show()
    }

    private fun afterDialog(action: Runnable) {
        afterDismiss = action
    }

    private var editingMembers: String? = null

    fun openMemberEditor(stack: HomeStore.Stack) {
        editingMembers = stack.key
        render()
    }

    fun closeMemberEditor() {
        editingMembers = null
    }

    fun tile(stack: HomeStore.Stack): View {
        stack.maxHostHeightPx = 0
        val tile = FrameLayout(activity).apply {
            // The provider owns the widget surface.
            Style.pad(this, 2)
        }
        val content = WidgetViewport(stack)
        tile.addView(content, FrameLayout.LayoutParams(-1, -1))
        if (!stack.ids.isEmpty()) {
            stack.selected = Math.floorMod(stack.selected, stack.ids.size)
            val selected = manager.getAppWidgetInfo(stack.ids[stack.selected])
            if (selected != null && Build.VERSION.SDK_INT >= 31) {
                stack.maxHostHeightPx = selected.maxResizeHeight
            }
            showWidget(content, stack, stack.ids[stack.selected])
        }
        if (activity.editing && editingMembers == stack.key && stack.ids.size > 1) {
            tile.addView(memberEditor(stack), FrameLayout.LayoutParams(-1, -1))
            return tile
        }
        if (activity.editing) {
            val name = tileName(stack)
            val face =
                View(activity).apply {
                    contentDescription = "Edit $name"
                    setOnClickListener { edit(stack, it) }
                    setOnLongClickListener {
                        activity.beginMove(tile, stack)
                        true
                    }
                }
            tile.addView(face, FrameLayout.LayoutParams(-1, -1))
            val size = Style.dp(activity, 44f)
            val inset = Style.dp(activity, 7f)
            val minus = Style.button(
                activity,
                "−",
                "Remove $name",
                InsetDrawable(Style.badge(activity), inset)
            ) { confirmRemove(stack) }
            tile.addView(minus, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.START))
            val corner =
                ImageButton(activity).apply {
                    background = InsetDrawable(Style.badge(activity), inset)
                    setPadding(0, 0, 0, 0)
                    setImageResource(R.drawable.ic_widget_resize)
                    contentDescription = "Resize $name"
                    setOnClickListener { resize(stack) }
                }
            tile.addView(
                corner,
                FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.END)
            )
            resizeHandle(corner, tile, stack)
            if (ValueAnimator.areAnimatorsEnabled()) {
                val rotation =
                    RotateAnimation(
                        -.45f,
                        .45f,
                        Animation.RELATIVE_TO_SELF,
                        .5f,
                        Animation.RELATIVE_TO_SELF,
                        .5f
                    )
                        .apply {
                            duration = 175L
                            repeatMode = Animation.REVERSE
                            repeatCount = Animation.INFINITE
                            startOffset = (stack.key.hashCode() and 63).toLong()
                        }
                tile.startAnimation(rotation)
            }
        }
        return tile
    }

    private fun tileName(s: HomeStore.Stack): String = if (s.name != "Widgets") {
        s.name
    } else {
        when (s.ids.size) {
            0 -> "Widget"
            1 -> widgetName(s.ids.first())
            else -> "Widget stack"
        }
    }

    private fun widgetName(id: Int): String =
        manager.getAppWidgetInfo(id)?.loadLabel(activity.packageManager) ?: "Unavailable widget"

    private fun resizeHandle(handle: View, tile: View, stack: HomeStore.Stack) {
        val preview = Style.dropOutline(activity)
        var startX = 0f
        var startY = 0f
        var width = stack.w
        var height = stack.h
        var moved = false
        handle.setOnTouchListener { _, event ->
            val grid = tile.parent as? GridSurface ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    moved = false
                    width = stack.w
                    height = stack.h
                    handle.parent.requestDisallowInterceptTouchEvent(true)
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    moved =
                        moved ||
                        maxOf(abs(dx), abs(dy)) >
                        ViewConfiguration.get(activity).scaledTouchSlop
                    width = (stack.w + (dx / grid.cellW()).roundToInt()).coerceIn(1, HomeStore.COLS)
                    height =
                        (stack.h + (dy / grid.cellH()).roundToInt()).coerceIn(
                            1,
                            HomeStore.HOME_ROWS
                        )
                    val at =
                        if (store.vacant(stack, stack.page, stack.x, stack.y, width, height)) {
                            intArrayOf(stack.x, stack.y)
                        } else {
                            store.findFree(stack, stack.page, width, height)
                        }
                    grid.overlay.remove(preview)
                    if (at != null && moved) {
                        preview.bounds = grid.bounds(at[0], at[1], width, height)
                        grid.overlay.add(preview)
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    grid.overlay.remove(preview)
                    handle.parent.requestDisallowInterceptTouchEvent(false)
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (!moved) {
                            handle.performClick()
                        } else if (WidgetSizing.fit(activity, stack, width, height)) {
                            stack.autoSize = false
                            store.save()
                            render()
                        } else {
                            Style.toast(activity, "No room for that size")
                        }
                    }
                }
            }
            true
        }
    }

    private fun showWidget(container: FrameLayout, stack: HomeStore.Stack, id: Int) {
        container.removeAllViews()
        container.addView(widgetView(container, stack, id), FrameLayout.LayoutParams(-1, -1))
    }

    private fun reconnectButton(
        id: Int,
        pick: () -> Unit,
        connect: (AppWidgetProviderInfo) -> Unit
    ): View {
        val saved = HomeSettings.preferences(
            activity,
            "layout"
        ).getString("widgetProvider$id", null)
        val component = saved?.let(android.content.ComponentName::unflattenFromString)
        val provider =
            AppWidgetManager.getInstance(activity).installedProviders.firstOrNull {
                it.provider == component
            }
        val name = provider?.loadLabel(activity.packageManager) ?: component?.shortClassName
        return android.widget.Button(activity).apply {
            backgroundTintList = null
            background = Style.feedback()
            Style.legible(this)
            text = if (name == null) "Reconnect widget" else "Reconnect widget\n$name"
            gravity = Gravity.CENTER
            setOnClickListener {
                when {
                    provider != null -> connect(provider)

                    component == null -> pick()

                    else -> {
                        Glass.Builder(activity)
                            .setTitle("Widget app unavailable")
                            .setMessage(
                                "Install ${component.packageName} to reconnect this widget, " +
                                    "or choose another widget for this spot."
                            )
                            .setPositiveButton("Choose widget") { _, _ -> pick() }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            }
        }
    }

    private fun widgetView(container: FrameLayout, stack: HomeStore.Stack, id: Int): View {
        if (id < -1) {
            return reconnectButton(id, { pick(stack, id) }) { provider ->
                if (store.pending() != -1) pendingMenu() else beginBind(stack, provider, id)
            }.apply {
                setOnLongClickListener {
                    edit(stack, it)
                    true
                }
            }
        }
        val info = manager.getAppWidgetInfo(id)
        if (info == null) {
            val unavailable = Style.text(activity, "Widget unavailable", 14, Style.MUTED)
            unavailable.gravity = Gravity.CENTER
            unavailable.setOnLongClickListener { v: View? ->
                edit(stack, unavailable)
                true
            }
            return unavailable
        }
        try {
            val hosted = host.createView(activity, id, info)
            hosted.setPadding(0, 0, 0, 0)
            val touch = StackTouch(activity, stack, container)
            touch.addView(hosted, FrameLayout.LayoutParams(-1, -1))
            hosted.addOnLayoutChangeListener(
                object : OnLayoutChangeListener {
                    var lastW: Int = -1
                    var lastH: Int = -1

                    override fun onLayoutChange(
                        x: View,
                        l: Int,
                        t: Int,
                        r: Int,
                        b: Int,
                        ol: Int,
                        ot: Int,
                        or: Int,
                        ob: Int
                    ) {
                        val w = Math.round((r - l) / activity.resources.displayMetrics.density)
                        val h = Math.round((b - t) / activity.resources.displayMetrics.density)
                        if (w > 0 && h > 0 && (w != lastW || h != lastH)) {
                            lastW = w
                            lastH =
                                h // This host removes framework padding. Report its actual content
                            // box.
                            val sizes = Bundle()
                            sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w)
                            sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
                            sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h)
                            sizes.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
                            if (Build.VERSION.SDK_INT >= 31) {
                                val boxes = ArrayList<SizeF>()
                                boxes.add(SizeF(w.toFloat(), h.toFloat()))
                                sizes.putParcelableArrayList(
                                    AppWidgetManager.OPTION_APPWIDGET_SIZES,
                                    boxes
                                )
                            }
                            manager.updateAppWidgetOptions(id, sizes)
                        }
                    }
                }
            )
            return touch
        } catch (e: Exception) {
            error("Couldn't display this widget", e)
            return View(activity)
        }
    }

    /** Finger-driven native layers. Selection is committed only after a successful settle. */
    internal inner class StackMotion(val stack: HomeStore.Stack, val viewport: WidgetViewport) {
        val outgoing: View = viewport.getChildAt(0)
        var incoming: View? = null
        var direction: Int = 0
        var target: Int = 0
        var progress: Float = 0f
        var animation: ValueAnimator? = null
        var finished: Boolean = false

        init {
            viewport.motion = this
            viewport.tag = "stack-drag"
            motions.add(this)
        }

        fun drag(dy: Float) {
            val next = if (dy < 0) 1 else -1
            if (incoming == null || next != direction) {
                if (incoming != null) viewport.removeView(incoming)
                direction = next
                target = Math.floorMod(stack.selected + direction, stack.ids.size)
                incoming = widgetView(viewport, stack, stack.ids[target])
                viewport.addView(incoming, FrameLayout.LayoutParams(-1, -1))
            }
            frame(
                min(1.0, (abs(dy.toDouble()) / max(1.0, viewport.height.toDouble())).toDouble())
                    .toFloat()
            )
        }

        fun frame(value: Float) {
            progress = value
            viewport.invalidate()
            val h = viewport.height.toFloat()
            if (!ValueAnimator.areAnimatorsEnabled()) {
                incoming!!.visibility = View.INVISIBLE
                return
            }
            incoming!!.visibility = View.VISIBLE
            for (v in arrayOf(outgoing, checkNotNull(incoming))) {
                v.cameraDistance = Style.dp(activity, 1600f).toFloat()
                v.pivotX = viewport.width / 2f
                v.pivotY = h / 2
            }
            outgoing.translationY = -direction * h * .62f * value
            outgoing.scaleX = 1 - .12f * value
            outgoing.scaleY = 1 - .12f * value
            outgoing.rotationX = direction * 12 * value
            incoming!!.translationY = direction * h * (1 - value)
            incoming!!.scaleX = .9f + .1f * value
            incoming!!.scaleY = .9f + .1f * value
            incoming!!.rotationX = -direction * 12 * (1 - value)
            // The arriving card occludes the receding card; provider contents are never flattened.
            viewport.bringChildToFront(incoming)
        }

        fun settle(velocity: Float, canceled: Boolean) {
            if (finished) return
            val commit =
                !canceled &&
                    (
                        progress >= .28f ||
                            (progress >= .06f && -direction * velocity > Style.dp(activity, 650f))
                        ) &&
                    progress * viewport.height - direction * velocity * .12f > 0
            if (incoming == null) {
                finish(false)
                return
            }
            if (!ValueAnimator.areAnimatorsEnabled()) {
                finish(commit)
                return
            }
            val end = (if (commit) 1 else 0).toFloat()
            val distance = (abs((end - progress).toDouble()) * viewport.height).toFloat()
            val duration =
                Math.round(
                    max(
                        100.0,
                        min(
                            320.0,
                            (
                                distance /
                                    max(
                                        Style.dp(activity, 800f).toDouble(),
                                        abs(velocity.toDouble())
                                    ) * 1000
                                )
                                .toDouble()
                        )
                    )
                        .toFloat()
                )
                    .toLong()
            viewport.tag = "stack-settle"
            val animator = ValueAnimator.ofFloat(progress, end)
            animation = animator
            viewport.animation = animation
            animator.setDuration(duration)
            animator.setInterpolator(PathInterpolator(.18f, .82f, .22f, 1f))
            animator.addUpdateListener(
                AnimatorUpdateListener { a: ValueAnimator -> frame(a.animatedValue as Float) }
            )
            animator.addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) {
                        if (!finished) finish(commit)
                    }
                }
            )
            animator.start()
        }

        fun reset(v: View) {
            v.translationY = 0f
            v.scaleX = 1f
            v.scaleY = 1f
            v.rotationX = 0f
            v.alpha = 1f
            v.visibility = View.VISIBLE
        }

        fun finish(commit: Boolean) {
            if (finished) return
            finished = true
            if (commit && incoming != null) {
                stack.selected = target
                store.save()
                viewport.removeView(outgoing)
                reset(incoming!!)
            } else {
                if (incoming != null) viewport.removeView(incoming)
                reset(outgoing)
            }
            indicatorStack = stack.key
            indicatorUntil = SystemClock.uptimeMillis() + 650
            viewport.invalidate()
            viewport.motion = null
            viewport.animation = null
            viewport.tag = null
            motions.remove(this)
            if (commit) {
                activity.syncSelectedWidget(stack)
            }
            if (commit && stack.autoSize) {
                if (!WidgetSizing.fitSelected(activity, stack)) {
                    Style.toast(
                        activity,
                        "No room for this widget’s default size. Move the stack or choose " +
                            "dimensions."
                    )
                }
                viewport.post { render() }
            }
        }

        fun cancel() {
            if (finished) return
            val running = animation
            finish(false)
            running?.cancel()
        }
    }

    private var indicatorStack: String? = null
    private var indicatorUntil = 0L

    internal inner class WidgetViewport(private val stack: HomeStore.Stack) :
        FrameLayout(activity) {
        private val dots = Paint(Paint.ANTI_ALIAS_FLAG)
        private val density = resources.displayMetrics.density

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (activity.editing || stack.ids.size < 2) return
            val drag = motion
            val remaining = indicatorUntil - SystemClock.uptimeMillis()
            if (drag == null && (indicatorStack != stack.key || remaining <= 0)) return
            val opacity = if (drag != null) 1f else (remaining / 220f).coerceIn(0f, 1f)
            val active = if (drag != null && drag.progress >= .5f) drag.target else stack.selected
            val spacing = min(7f * density, height.toFloat() / (stack.ids.size + 1))
            val radius = min(2f * density, spacing * .35f)
            for (i in stack.ids.indices) {
                val y = height / 2f + (i - stack.ids.lastIndex / 2f) * spacing
                val x = width - 6f * density
                dots.color = android.graphics.Color.BLACK
                dots.alpha = (90 * opacity).toInt()
                canvas.drawCircle(x, y, radius + .5f * density, dots)
                dots.color = android.graphics.Color.WHITE
                dots.alpha = ((if (i == active) 245 else 110) * opacity).toInt()
                canvas.drawCircle(x, y, radius, dots)
            }
            if (drag == null) postInvalidateDelayed((remaining - 220).coerceAtLeast(16))
        }

        var animation: ValueAnimator? = null
        var motion: StackMotion? = null

        init {
            clipChildren = true
            clipToPadding = true
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean =
            animation != null || super.onInterceptTouchEvent(e)

        override fun onTouchEvent(e: MotionEvent): Boolean =
            animation != null || super.onTouchEvent(e)

        override fun onDetachedFromWindow() {
            motion?.cancel()
            super.onDetachedFromWindow()
        }
    }

    private fun scrollable(v: View, direction: Int, horizontal: Boolean): Boolean {
        if (
            if (horizontal) v.canScrollHorizontally(direction) else v.canScrollVertically(direction)
        ) {
            return true
        }
        if (v is ViewGroup) {
            val g = v
            for (i in 0..<g.childCount) {
                if (scrollable(g.getChildAt(i), direction, horizontal)) {
                    return true
                }
            }
        }
        return false
    }

    /** A provider scroll wins for the whole gesture, including when it reaches its edge. */
    internal inner class StackTouch(a: HomeActivity?, val stack: HomeStore.Stack, c: FrameLayout) :
        FrameLayout(a!!) {
        val content: WidgetViewport = c as WidgetViewport
        var downX: Float = 0f
        var downY: Float = 0f
        var cycling: Boolean = false
        var moved: Boolean = false
        var providerScroll: Boolean = false
        var multiple: Boolean = false
        var velocity: VelocityTracker? = null
        val holdHandler: Handler = Handler(Looper.getMainLooper())
        val hold: Runnable = Runnable {
            if (!moved && !multiple) {
                moved = true
                if (activity.editing) activity.beginMove(this, stack) else performLongClick()
            }
        }

        init {
            setOnLongClickListener {
                edit(stack, this)
                true
            }
        }

        fun start(e: MotionEvent) {
            downX = e.rawX
            downY = e.rawY
            multiple = false
            providerScroll = multiple
            moved = providerScroll
            cycling = moved
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
            track(e)
            holdHandler.removeCallbacks(hold)
            holdHandler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
        }

        fun track(e: MotionEvent) {
            if (velocity == null) return
            val raw = MotionEvent.obtain(e)
            raw.offsetLocation(e.rawX - e.x, e.rawY - e.y)
            velocity!!.addMovement(raw)
            raw.recycle()
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            val action = e.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                start(e)
                return activity.editing
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                multiple = true
                holdHandler.removeCallbacks(hold)
                return false
            }
            if (action == MotionEvent.ACTION_MOVE) {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                val slop = ViewConfiguration.get(activity).scaledTouchSlop
                if (abs(dx.toDouble()) > slop || abs(dy.toDouble()) > slop) {
                    moved = true
                    holdHandler.removeCallbacks(hold)
                }
                if (activity.editing) return true
                if (
                    !multiple &&
                    abs(dy.toDouble()) > slop &&
                    abs(dy.toDouble()) > abs(dx.toDouble()) * 1.3f
                ) {
                    providerScroll =
                        providerScroll or
                        (
                            scrollable(getChildAt(0), if (dy < 0) 1 else -1, false) ||
                                scrollable(getChildAt(0), if (dy < 0) -1 else 1, false)
                            )
                    if (providerScroll) return false
                    if (stack.ids.size > 1) {
                        cycling = true
                        parent.requestDisallowInterceptTouchEvent(true)
                        StackMotion(stack, content).drag(dy)
                        return true
                    }
                }
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                holdHandler.removeCallbacks(hold)
                if (velocity != null) {
                    velocity!!.recycle()
                    velocity = null
                }
            }
            return cycling
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val action = e.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                start(e)
                return true
            }
            track(e)
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                multiple = true
                holdHandler.removeCallbacks(hold)
                if (content.motion != null) content.motion!!.cancel()
                return true
            }
            if (action == MotionEvent.ACTION_MOVE) {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (abs(dx.toDouble()) > 8 || abs(dy.toDouble()) > 8) {
                    moved = true
                    holdHandler.removeCallbacks(hold)
                }
                // A nonclickable provider can leave DOWN with this wrapper, so no child
                // interception occurs on MOVE. Start the same stack gesture here too.
                if (
                    !cycling &&
                    !multiple &&
                    !activity.editing &&
                    stack.ids.size > 1 &&
                    abs(dy.toDouble()) > ViewConfiguration.get(activity).scaledTouchSlop &&
                    abs(dy.toDouble()) > abs(dx.toDouble()) * 1.3f
                ) {
                    providerScroll =
                        providerScroll or
                        (
                            scrollable(getChildAt(0), 1, false) ||
                                scrollable(getChildAt(0), -1, false)
                            )
                    if (!providerScroll) {
                        cycling = true
                        parent.requestDisallowInterceptTouchEvent(true)
                        StackMotion(stack, content)
                    }
                }
                if (cycling && !multiple && content.motion != null) {
                    content.motion!!.drag(e.rawY - downY)
                }
                return true
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                holdHandler.removeCallbacks(hold)
                parent.requestDisallowInterceptTouchEvent(false)
                var speed = 0f
                if (velocity != null) {
                    velocity!!.computeCurrentVelocity(1000)
                    speed = velocity!!.yVelocity
                    velocity!!.recycle()
                    velocity = null
                }
                if (content.motion != null) {
                    content.motion!!.settle(speed, action == MotionEvent.ACTION_CANCEL || multiple)
                } else if (
                    action == MotionEvent.ACTION_UP && activity.editing && !moved && !multiple
                ) {
                    edit(stack, this)
                }
                cycling = false
                return true
            }
            return true
        }

        override fun onDetachedFromWindow() {
            holdHandler.removeCallbacksAndMessages(null)
            if (velocity != null) {
                velocity!!.recycle()
                velocity = null
            }
            super.onDetachedFromWindow()
        }
    }

    fun edit(s: HomeStore.Stack, anchor: View) {
        if (dialog != null) return
        val actions = linkedMapOf<String, () -> Unit>()
        if (s.ids.size > 1) {
            actions["Edit Stack"] = {
                editingMembers = s.key
                if (activity.editing) render() else activity.setEditing(true)
            }
        }
        val id = s.ids.getOrNull(s.selected)
        val info = id?.takeIf { it > 0 }?.let(manager::getAppWidgetInfo)
        if (id != null && info?.configure != null &&
            info.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
        ) {
            actions["Edit Widget"] = {
                try {
                    host.startAppWidgetConfigureActivityForResult(
                        activity,
                        id,
                        0,
                        RECONFIGURE,
                        null
                    )
                } catch (e: Exception) {
                    error("Widget settings couldn't open", e)
                }
            }
        }
        if (s.ids.isEmpty()) actions["Add Widget"] = { pick(s) }
        actions["Resize"] = { resize(s) }
        if (!activity.editing) actions["Edit Home Screen"] = { activity.setEditing(true) }
        if (activity.editing) {
            actions["Rename"] = { rename(s) }
            actions[if (s.page == 0) "Move to home" else "Move to widgets"] = {
                val page = 1 - s.page
                val at = store.findFree(s, page, s.w, s.h)
                if (at == null) {
                    Style.toast(activity, "No room on that page")
                } else {
                    store.move(s, page, at[0], at[1])
                    activity.pages.show(page, false)
                    render()
                }
            }
            if (s.ids.size >
                1
            ) {
                actions["Remove Shown Widget"] = { confirmRemove(s, s.ids[s.selected]) }
            }
        }
        actions[if (s.ids.size > 1) "Remove Stack" else "Remove Widget"] = { confirmRemove(s) }
        activity.showEditMenu(anchor, actions)
    }

    private fun confirmRemove(s: HomeStore.Stack, member: Int? = null) {
        val subject = if (member == null && s.ids.size > 1) "stack and its widgets" else "widget"
        show(
            Glass.Builder(activity)
                .setTitle("Remove $subject?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove") { _, _ ->
                    val removed = if (member == null) s.ids.toList() else listOf(member)
                    s.ids.removeAll(removed.toSet())
                    if (s.ids.isEmpty()) store.stacks.remove(s)
                    s.selected = s.selected.coerceAtMost(s.ids.lastIndex).coerceAtLeast(0)
                    store.save()
                    if (
                        s.key == store.pendingStack() &&
                        (
                            member == null ||
                                member == store.prefs.getInt("pendingReplacement", 0)
                            )
                    ) {
                        cancelPending()
                    }
                    for (id in removed) {
                        if (id > 0) host.deleteAppWidgetId(id)
                    }
                    render()
                }
                .create()
        )
    }

    private fun memberEditor(s: HomeStore.Stack): View {
        val body = Style.col(activity)
        body.background = activity.glass.surface(0)
        val rows = Style.col(activity)
        val scroll = ScrollView(activity).apply { addView(rows) }
        body.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        for ((index, id) in s.ids.withIndex()) {
            val row = Style.row(activity)
            val name = widgetName(id)
            val label =
                Style.button(activity, name, "Show or drag $name") {
                    s.selected = index
                    store.save()
                    closeMemberEditor()
                    render()
                }
            label.textSize = 16f
            label.isSelected = index == s.selected
            label.setOnLongClickListener {
                activity.beginMove(it, s, id)
                true
            }
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(
                Style.button(activity, "↗", "Move $name out of stack") {
                    if (store.detach(s, id)) {
                        render()
                    } else {
                        Style.toast(activity, "No room on this page")
                    }
                }
            )
            row.setOnDragListener { view, event ->
                val drag =
                    event.localState as? HomeStore.DragItem ?: return@setOnDragListener false
                val moved = drag.widgetId ?: return@setOnDragListener false
                if (drag.placement !== s) return@setOnDragListener false
                when (event.action) {
                    DragEvent.ACTION_DRAG_ENTERED -> view.alpha = .65f

                    DragEvent.ACTION_DRAG_EXITED,
                    DragEvent.ACTION_DRAG_ENDED -> {
                        view.alpha = 1f
                    }

                    DragEvent.ACTION_DROP -> {
                        store.reorder(s, moved, index)
                        view.post { render() }
                    }
                }
                true
            }
            rows.addView(row)
        }
        body.addView(
            Style.button(activity, "Done", "Done editing stack") {
                closeMemberEditor()
                render()
            }
                .apply { textSize = 14f },
            LinearLayout.LayoutParams(-1, Style.dp(activity, 36f))
        )
        return body
    }

    private fun rename(s: HomeStore.Stack) {
        val input = EditText(activity).apply {
            backgroundTintList = null
            background = null
            Style.pad(this, 12)
        }
        input.setSingleLine()
        input.setText(s.name)
        Style.pad(input, 20)
        show(
            Glass.Builder(activity)
                .setTitle("Name")
                .setView(input)
                .setPositiveButton("Save") { d: DialogInterface?, n: Int ->
                    val name = input.text.toString().trim { it <= ' ' }
                    if (!name.isEmpty()) {
                        s.name = name
                        store.save()
                        render()
                    }
                }
                .setNegativeButton("Cancel", null)
                .create()
        )
    }

    private fun resize(s: HomeStore.Stack) {
        val body = Style.col(activity)
        Style.pad(body, 20)
        body.addView(
            Style.text(
                activity,
                "Columns × rows. Moves to a free position if needed.",
                15,
                Style.MUTED
            )
        )
        val row = Style.row(activity)
        val columns = NumberPicker(activity)
        val rows = NumberPicker(activity)
        columns.textColor = Style.ink(activity, Style.INK)
        rows.textColor = Style.ink(activity, Style.INK)
        columns.minValue = 1
        columns.maxValue = 4
        columns.value = s.w
        columns.wrapSelectorWheel = false
        columns.contentDescription = "Widget columns"
        rows.minValue = 1
        rows.maxValue = 6
        rows.value = s.h
        rows.wrapSelectorWheel = false
        rows.contentDescription = "Widget rows"
        row.addView(columns, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Style.text(activity, "×", 22, Style.INK))
        row.addView(rows, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(row)
        val size =
            Glass.Builder(activity)
                .setTitle("Widget size")
                .setView(body)
                .setPositiveButton("Resize", null)
                .setNeutralButton("Fit selected widget", null)
                .setNegativeButton("Cancel", null)
                .create()
        size.setOnShowListener { d: DialogInterface? ->
            size.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { v: View? ->
                if (!WidgetSizing.fit(activity, s, columns.value, rows.value)) {
                    Style.toast(activity, "No free rectangle of that size on this page")
                    return@setOnClickListener
                }
                s.autoSize = false
                store.save()
                render()
                size.dismiss()
            }
            size.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { v: View? ->
                if (s.ids.isEmpty()) return@setOnClickListener
                val info = manager.getAppWidgetInfo(s.ids[Math.floorMod(s.selected, s.ids.size)])
                if (info != null) {
                    val dims = WidgetSizing.preferred(activity, info)
                    if (!WidgetSizing.fit(activity, s, dims!![0], dims[1])) {
                        Style.toast(activity, "No free rectangle for this widget")
                        return@setOnClickListener
                    }
                    s.autoSize = true
                    store.save()
                    render()
                    size.dismiss()
                }
            }
        }
        show(size)
    }

    fun pick(stack: HomeStore.Stack? = null, replacement: Int = 0, page: Int = stack?.page ?: 0) {
        if (dialog != null) return
        if (store.pending() != -1) {
            pendingMenu()
            return
        }
        val providers = ArrayList(manager.getInstalledProvidersForProfile(Process.myUserHandle()))
        providers.removeIf { p: AppWidgetProviderInfo ->
            (p.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) == 0
        }
        lateinit var picker: AlertDialog
        val contents =
            WidgetPicker(activity, providers) { provider: AppWidgetProviderInfo ->
                afterDialog { beginBind(stack, provider, replacement, page) }
                picker.dismiss()
            }
        picker =
            Glass.Builder(activity)
                .setTitle("Add widget")
                .setView(contents.view)
                .setNegativeButton("Cancel", null)
                .create()
        show(picker)
    }

    private fun pendingMenu() {
        show(
            Glass.Builder(activity)
                .setTitle("Widget setup unfinished")
                .setItems(arrayOf("Continue setup", "Cancel setup")) {
                        d: DialogInterface?,
                        n: Int
                    ->
                    afterDialog { if (n == 0) resumePending() else cancelPending() }
                }
                .create()
        )
    }

    fun label(p: AppWidgetProviderInfo): String {
        var app =
            try {
                activity.packageManager
                    .getApplicationLabel(
                        activity.packageManager.getReceiverInfo(p.provider, 0).applicationInfo
                    )
                    .toString()
            } catch (e: Exception) {
                p.provider.packageName
            }
        return app + " · " + p.loadLabel(activity.packageManager)
    }

    @JvmOverloads
    fun beginBind(
        stack: HomeStore.Stack?,
        provider: AppWidgetProviderInfo,
        replacement: Int = 0,
        page: Int = stack?.page ?: 0
    ) {
        if (store.pending() != -1) return
        if (stack == null) {
            val (w, h) = WidgetSizing.preferred(activity, provider)
            if (store.findFree(null, page, w, h) == null) {
                Style.toast(activity, "No free space for this widget")
                return
            }
        } else if (stack.ids.isEmpty() && stack.autoSize) {
            val size = WidgetSizing.preferred(activity, provider)
            if (!WidgetSizing.fit(activity, stack, size[0], size[1])) {
                Style.toast(activity, "No free space for this widget")
                return
            }
        }
        val id = host.allocateAppWidgetId()
        store.pending(
            id,
            stack?.key ?: "new:$page",
            replacement,
            provider.provider.flattenToString()
        )
        try {
            if (
                manager.bindAppWidgetIdIfAllowed(id, provider.profile, provider.provider, Bundle())
            ) {
                configure(id)
            } else {
                activity.startActivityForResult(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                        .putExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE,
                            provider.profile
                        ),
                    BIND
                )
            }
        } catch (e: Exception) {
            cancelPending()
            error("Couldn't add this widget", e)
        }
    }

    private fun configure(id: Int) {
        val info = manager.getAppWidgetInfo(id)
        if (info == null) {
            cancelPending()
            return
        }
        if (info.configure != null) {
            try {
                val options = ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) {
                    options.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
                host.startAppWidgetConfigureActivityForResult(
                    activity,
                    id,
                    0,
                    CONFIGURE,
                    options.toBundle()
                )
            } catch (e: Exception) {
                cancelPending()
                error("Widget setup couldn't open", e)
            }
        } else {
            finishPending()
        }
    }

    fun result(request: Int, result: Int, data: Intent?) {
        if (request != BIND && request != CONFIGURE) return
        val id = store.pending()
        if (id == -1) return
        if (result != Activity.RESULT_OK) {
            cancelPending()
            return
        }
        if (request == BIND) configure(id) else finishPending()
    }

    private fun finishPending() {
        val id = store.pending()
        if (id < 0) return
        val key = store.pendingStack()
        val info = manager.getAppWidgetInfo(id)
        val page = newPage(key)
        val replacement = store.prefs.getInt("pendingReplacement", 0)
        val stack =
            store.stacks.firstOrNull { id in it.ids }
                ?: if (page != null && info != null) {
                    val (width, height) = WidgetSizing.preferred(activity, info)
                    store.standalone(page, width, height)?.also { store.stacks.add(it) }
                } else if (replacement < -1) {
                    store.stacks.firstOrNull { replacement in it.ids }
                } else {
                    store.find(key)
                }
        if (stack == null || info == null) {
            cancelPending()
            return
        }
        stack.selected = RestoredWidgets.place(stack.ids, id, replacement)
        store.prefs
            .edit()
            .putString("widgetProvider$id", info.provider.flattenToString())
            .remove("widgetProvider$replacement")
            .apply()
        store.save()
        store.clearPending()
        activity.pages.show(stack.page, false)
        render()
    }

    fun cancelPending() {
        val id = store.pending()
        store.clearPending()
        if (id != -1) host.deleteAppWidgetId(id)
        render()
    }

    private fun newPage(key: String?): Int? = when (key) {
        "new:0" -> 0
        "new:1" -> 1
        else -> null
    }

    private fun resumePending() {
        val id = store.pending()
        if (id == -1) return
        if (manager.getAppWidgetInfo(id) != null) {
            configure(id)
            return
        }
        val page = newPage(store.pendingStack())
        val s = store.find(store.pendingStack())
        val provider = store.prefs.getString("pendingProvider", "")
        val replacement = store.prefs.getInt("pendingReplacement", 0)
        cancelPending()
        if (s != null || page != null) {
            for (p in manager.installedProviders) {
                if (p.provider.flattenToString() == provider) {
                    beginBind(s, p, replacement, page ?: s!!.page)
                    return
                }
            }
        }
    }

    companion object {
        const val HOST: Int = 61427
        const val BIND: Int = 71
        const val CONFIGURE: Int = 72
        private const val RECONFIGURE = 73
    }
}
