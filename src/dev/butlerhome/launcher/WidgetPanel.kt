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
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.text.TextUtils
import android.util.Log
import android.util.SizeF
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.View.OnLayoutChangeListener
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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

    fun tile(stack: HomeStore.Stack): View {
        stack.maxHostHeightPx = 0
        val tile = StackTile()
        val content: FrameLayout = WidgetViewport(activity)
        tile.addView(content, FrameLayout.LayoutParams(-1, -1))
        if (!stack.ids.isEmpty()) {
            stack.selected = Math.floorMod(stack.selected, stack.ids.size)
            val selected = manager.getAppWidgetInfo(stack.ids[stack.selected])
            if (selected != null && Build.VERSION.SDK_INT >= 31) {
                stack.maxHostHeightPx = selected.maxResizeHeight
            }
            showWidget(content, stack, stack.ids[stack.selected])
        }
        if (activity.editing) {
            val controls = Style.row(activity)
            controls.background = activity.glass.surface(22, LiquidGlass.CONTROL)
            controls.setPadding(Style.dp(activity, 4f), 0, 0, 0)
            val title = Style.text(activity, stack.name, 12, Style.INK)
            title.setSingleLine()
            title.ellipsize = TextUtils.TruncateAt.END
            title.gravity = Gravity.CENTER_VERTICAL
            title.setPadding(Style.dp(activity, 6f), 0, Style.dp(activity, 4f), 0)
            title.contentDescription = "Edit " + stack.name
            title.setOnClickListener { v: View? -> edit(stack) }
            title.setOnLongClickListener { v: View? ->
                activity.beginMove(tile, stack)
                true
            }
            controls.addView(title, LinearLayout.LayoutParams(-2, -1))
            val move = Style.button(activity, "⠿", "Hold and drag " + stack.name + " to move") {}
            move.textSize = 20f
            move.background = null
            move.tooltipText = "Hold and drag to move"
            move.setOnLongClickListener { v: View? ->
                activity.beginMove(tile, stack)
                true
            }
            controls.addView(move, LinearLayout.LayoutParams(Style.dp(activity, 44f), -1))
            tile.title = title
            tile.move = move
            val menu =
                Style.button(activity, "⋯", "Widget options for " + stack.name) { edit(stack) }
            menu.background = null
            menu.textSize = 22f
            controls.addView(menu, LinearLayout.LayoutParams(Style.dp(activity, 44f), -1))
            val at =
                FrameLayout.LayoutParams(-2, Style.dp(activity, 44f), Gravity.TOP or Gravity.LEFT)
            at.setMargins(Style.dp(activity, 4f), Style.dp(activity, 4f), Style.dp(activity, 4f), 0)
            tile.addView(controls, at)
            tile.setOnLongClickListener { v: View? ->
                activity.beginMove(tile, stack)
                true
            }
        }
        return tile
    }

    /** Controls fit the placed rectangle; provider content always fills the same box. */
    internal inner class StackTile : FrameLayout(activity) {
        var title: TextView? = null
        var move: View? = null

        override fun onMeasure(width: Int, height: Int) {
            if (title != null) {
                val available =
                    max(0.0, (MeasureSpec.getSize(width) - Style.dp(activity, 8f)).toDouble())
                        .toInt()
                val handle = available >= Style.dp(activity, 160f)
                move!!.visibility = if (handle) VISIBLE else GONE
                title!!.maxWidth =
                    max(
                            0.0,
                            min(
                                Style.dp(activity, 136f).toDouble(),
                                (available - Style.dp(activity, (if (handle) 92 else 48).toFloat()))
                                    .toDouble(),
                            ),
                        )
                        .toInt()
            }
            super.onMeasure(width, height)
        }
    }

    private fun showWidget(container: FrameLayout, stack: HomeStore.Stack, id: Int) {
        container.removeAllViews()
        container.addView(widgetView(container, stack, id), FrameLayout.LayoutParams(-1, -1))
    }

    private fun widgetView(container: FrameLayout, stack: HomeStore.Stack, id: Int): View {
        if (id < -1)
            return RestoredWidgets.button(activity, id, { pick(stack, id) }) { provider ->
                if (store.pending() != -1) pendingMenu() else beginBind(stack, provider, id)
            }
        val info = manager.getAppWidgetInfo(id)
        if (info == null) {
            val unavailable = Style.text(activity, "Widget unavailable", 14, Style.MUTED)
            unavailable.gravity = Gravity.CENTER
            unavailable.setOnLongClickListener { v: View? ->
                activity.setEditing(true)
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
                        ob: Int,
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
                                    boxes,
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
                    (progress >= .28f ||
                        progress >= .06f && -direction * velocity > Style.dp(activity, 650f)) &&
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
                                    (distance /
                                            max(
                                                Style.dp(activity, 800f).toDouble(),
                                                abs(velocity.toDouble()),
                                            ) * 1000)
                                        .toDouble(),
                                ),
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
                        "No room for this widget’s default size. Move the stack or choose dimensions.",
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

    internal inner class WidgetViewport(c: Context?) : FrameLayout(c!!) {
        var animation: ValueAnimator? = null
        var motion: StackMotion? = null

        init {
            clipChildren = true
            clipToPadding = true
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            return animation != null || super.onInterceptTouchEvent(e)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            return animation != null || super.onTouchEvent(e)
        }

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
                if (activity.editing) activity.beginMove(this, stack) else activity.setEditing(true)
            }
        }

        init {
            isLongClickable = true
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
                            (scrollable(getChildAt(0), if (dy < 0) 1 else -1, false) ||
                                scrollable(getChildAt(0), if (dy < 0) -1 else 1, false))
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
                            (scrollable(getChildAt(0), 1, false) ||
                                scrollable(getChildAt(0), -1, false))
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
                    edit(stack)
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

    fun edit(s: HomeStore.Stack) {
        if (dialog != null) return
        show(
            Glass.Builder(activity)
                .setTitle(s.name)
                .setItems(
                    arrayOf(
                        "Add widget",
                        "Choose widget",
                        "Resize",
                        "Rename",
                        if (s.page == 0) "Move to home" else "Move to widgets",
                        "Remove current widget",
                        "Delete stack",
                    )
                ) { v: DialogInterface?, n: Int ->
                    afterDialog {
                        if (n == 0) {
                            pick(s)
                        } else if (n == 1) {
                            chooseWidget(s)
                        } else if (n == 2) {
                            resize(s)
                        } else if (n == 3) {
                            rename(s)
                        } else if (n == 4) {
                            val page = 1 - s.page
                            val at = store.findFree(s, page, s.w, s.h)
                            if (at == null) {
                                Style.toast(activity, "No room on that page")
                            } else {
                                store.move(s, page, at[0], at[1])
                                activity.pages.show(page, false)
                                render()
                            }
                        } else if (n == 5 && !s.ids.isEmpty()) {
                            val id = s.ids.removeAt(Math.floorMod(s.selected, s.ids.size))
                            if (id > 0) host.deleteAppWidgetId(id)
                            store.save()
                            render()
                        } else if (n == 6) {
                            show(
                                Glass.Builder(activity)
                                    .setTitle("Delete stack?")
                                    .setMessage("Removes its widgets from Butler Home.")
                                    .setPositiveButton("Delete") { d: DialogInterface?, w: Int ->
                                        store.stacks.remove(s)
                                        for (id in s.ids) {
                                            if (id > 0) host.deleteAppWidgetId(id)
                                        }
                                        if (s.key == store.pendingStack()) cancelPending()
                                        store.save()
                                        render()
                                    }
                                    .setNegativeButton("Cancel", null)
                                    .create()
                            )
                        }
                    }
                }
                .create()
        )
    }

    private fun rename(s: HomeStore.Stack) {
        val input = EditText(activity)
        input.setSingleLine()
        input.setText(s.name)
        Style.pad(input, 20)
        show(
            Glass.Builder(activity)
                .setTitle("Stack name")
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
                Style.MUTED,
            )
        )
        val row = Style.row(activity)
        val columns = NumberPicker(activity)
        val rows = NumberPicker(activity)
        columns.minValue = 1
        columns.maxValue = 4
        columns.value = s.w
        columns.wrapSelectorWheel = false
        columns.contentDescription = "Stack columns"
        rows.minValue = 1
        rows.maxValue = 6
        rows.value = s.h
        rows.wrapSelectorWheel = false
        rows.contentDescription = "Stack rows"
        row.addView(columns, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(Style.text(activity, "×", 22, Style.INK))
        row.addView(rows, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(row)
        val size =
            Glass.Builder(activity)
                .setTitle("Stack dimensions")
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

    private fun chooseWidget(s: HomeStore.Stack) {
        val names = arrayOfNulls<String>(s.ids.size)
        for (i in names.indices) {
            val p = manager.getAppWidgetInfo(s.ids[i])
            names[i] = if (p == null) "Unavailable widget" else p.loadLabel(activity.packageManager)
        }
        show(
            Glass.Builder(activity)
                .setTitle("Show widget")
                .setSingleChoiceItems(names, s.selected) { d: DialogInterface, n: Int ->
                    s.selected = n
                    store.save()
                    render()
                    d.dismiss()
                }
                .create()
        )
    }

    @JvmOverloads
    fun pick(stack: HomeStore.Stack, replacement: Int = 0) {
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
                afterDialog { beginBind(stack, provider, replacement) }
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
                .setItems(arrayOf("Continue setup", "Cancel setup")) { d: DialogInterface?, n: Int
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
    fun beginBind(stack: HomeStore.Stack, provider: AppWidgetProviderInfo, replacement: Int = 0) {
        if (store.pending() != -1) return
        if (stack.ids.isEmpty() && stack.autoSize) {
            val size = WidgetSizing.preferred(activity, provider)
            if (!WidgetSizing.fit(activity, stack, size[0], size[1])) {
                Style.toast(activity, "No free space for this widget")
                return
            }
        }
        val id = host.allocateAppWidgetId()
        store.pending(id, stack.key, replacement, provider.provider.flattenToString())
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
                            provider.profile,
                        ),
                    BIND,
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
                    options.toBundle(),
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
        val stack = store.find(store.pendingStack())
        if (id < 0) return
        if (stack == null || manager.getAppWidgetInfo(id) == null) {
            cancelPending()
            return
        }
        val replacement = store.prefs.getInt("pendingReplacement", 0)
        stack.selected = RestoredWidgets.place(stack.ids, id, replacement)
        store.prefs
            .edit()
            .putString(
                "widgetProvider$id",
                manager.getAppWidgetInfo(id)?.provider?.flattenToString(),
            )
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

    private fun resumePending() {
        val id = store.pending()
        if (id == -1) return
        if (manager.getAppWidgetInfo(id) != null) {
            configure(id)
            return
        }
        val s = store.find(store.pendingStack())
        val provider = store.prefs.getString("pendingProvider", "")
        val replacement = store.prefs.getInt("pendingReplacement", 0)
        cancelPending()
        if (s != null) {
            for (p in manager.installedProviders) {
                if (p.provider.flattenToString() == provider) {
                    beginBind(s, p, replacement)
                    return
                }
            }
        }
    }

    companion object {
        const val HOST: Int = 61427
        const val BIND: Int = 71
        const val CONFIGURE: Int = 72
    }
}
