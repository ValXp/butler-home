package dev.butlerhome.launcher

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.view.DragEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.SeekBar
import dev.butlerhome.launcher.HomeStore.DragItem
import dev.butlerhome.launcher.HomeStore.Placement
import java.util.Arrays
import java.util.Stack
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Cells guide placement. Only the active drop destination is drawn. */
internal class GridSurface(val activity: HomeActivity, val page: Int) : ViewGroup(activity) {
    private var rows: Int = HomeStore.HOME_ROWS
    private var baseHeight = 0
    private var gridWidth = 0
    private var renderGeneration = 0
    private var blankX = 0f
    private var blankY = 0f
    private var verticalGesture = 0
    private var touchInWidget = false
    private var hoverX = -1
    private var hoverY = -1
    private var overIcon = false
    private var dragging: DragItem? = null
    private val dropOutline by lazy { Style.dropOutline(activity).also { it.callback = this } }
    private val dropGlyph = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = Style.dp(activity, 24f).toFloat()
        setShadowLayer(3f, 0f, 1f, android.graphics.Color.BLACK)
    }

    private fun isInWidget(x: Float, y: Float): Boolean {
        for (i in childCount - 1 downTo 0) {
            val child = getChildAt(i)
            if (child.tag !is HomeStore.Stack) continue
            if (x >= child.left && x < child.right && y >= child.top && y < child.bottom) {
                return true
            }
        }
        return false
    }

    private fun detectVerticalGesture(
        dx: Float,
        dy: Float,
        canSwipeDown: Boolean,
        canSwipeUp: Boolean
    ): Int {
        val trigger = Style.dp(activity, 24f)
        val absDx = abs(dx.toDouble())
        if (canSwipeDown && dy > trigger && dy > absDx * 1.5f) return 1
        if (canSwipeUp && -dy > trigger && -dy > absDx * 1.5f) return -1
        return 0
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        val canSwipeDown = activity.swipeDownNotificationsActive()
        val canSwipeUp = activity.swipeUpAppActive()
        if (page == 1 && !activity.editing && (canSwipeDown || canSwipeUp)) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    blankX = event.x
                    blankY = event.y
                    verticalGesture = 0
                    touchInWidget = isInWidget(event.x, event.y)
                }

                MotionEvent.ACTION_POINTER_DOWN -> {
                    touchInWidget = true
                    verticalGesture = 0
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!touchInWidget && verticalGesture == 0) {
                        val gesture = detectVerticalGesture(
                            event.x - blankX,
                            event.y - blankY,
                            canSwipeDown,
                            canSwipeUp
                        )
                        if (gesture != 0) {
                            verticalGesture = gesture
                            cancelLongPress()
                            parent.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                    }
                }

                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    verticalGesture = 0
                    touchInWidget = false
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Only touches unclaimed by child widgets arrive here. Never intercept provider gestures.
        val canSwipeDown = activity.swipeDownNotificationsActive()
        val canSwipeUp = activity.swipeUpAppActive()
        if (page == 1 && !activity.editing && (canSwipeDown || canSwipeUp)) {
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                blankX = event.x
                blankY = event.y
                verticalGesture = 0
                touchInWidget = false
            }
            if (action == MotionEvent.ACTION_MOVE && verticalGesture == 0) {
                val gesture = detectVerticalGesture(
                    event.x - blankX,
                    event.y - blankY,
                    canSwipeDown,
                    canSwipeUp
                )
                if (gesture != 0) {
                    verticalGesture = gesture
                    cancelLongPress()
                    parent.requestDisallowInterceptTouchEvent(true)
                }
            }
            if (action == MotionEvent.ACTION_UP && verticalGesture != 0) {
                val gesture = verticalGesture
                verticalGesture = 0
                touchInWidget = false
                val dy = event.y - blankY
                val threshold = Style.dp(activity, 64f)
                if (gesture > 0 && dy > threshold) {
                    activity.openNotifications()
                } else if (gesture < 0 && -dy > threshold) {
                    activity.openSwipeUpApp()
                }
                return true
            }
            if (action == MotionEvent.ACTION_CANCEL) {
                verticalGesture = 0
                touchInWidget = false
            }
        }
        return super.onTouchEvent(event)
    }

    fun render() {
        val scroll = if (parent is WidgetScroll) parent as WidgetScroll else null
        val y = scroll?.scrollY ?: 0
        val ticket = ++renderGeneration
        // A ViewGroup retains disappearing children until their legacy animation ends.
        for (index in 0 until childCount) {
            getChildAt(index).clearAnimation()
        }
        removeAllViews()
        rows = HomeStore.HOME_ROWS
        // Empty placements retain their cells in both modes, even without a normal tile.
        for (p in activity.store.placements()) {
            if (p.page == page) {
                rows = max(rows.toDouble(), (p.y + p.h).toDouble()).toInt()
                if (p is HomeStore.Stack && p.ids.isEmpty() && !activity.editing) continue
                val tile =
                    if (p is HomeStore.Stack) {
                        activity.widgets.tile(p)
                    } else {
                        activity.iconTile(p as HomeStore.Icon)
                    }
                tile!!.tag = p
                addView(tile)
            }
        }
        if (page == 0 && activity.editing) {
            val lastRow =
                activity.store.stacks.filter { it.page == page }.maxOfOrNull { it.y + it.h } ?: 0
            rows = maxOf(rows, lastRow + 1)
        }
        requestLayout()
        invalidate()
        scroll?.post { if (ticket == renderGeneration) scroll.scrollTo(0, y) }
    }

    /** App discovery cannot change widget placements or provider content. */
    fun refreshIcons() {
        for (i in 0..<childCount) {
            val old = getChildAt(i)
            val placement = old.tag as? HomeStore.Icon ?: continue
            val icon = activity.iconTile(placement)
            icon!!.tag = placement
            removeViewAt(i)
            addView(icon, i)
        }
    }

    private var rowOffsets = FloatArray(0)

    init {
        setWillNotDraw(false)
        clipChildren = false
        isLongClickable = true
        setOnLongClickListener { v: View? ->
            activity.setEditing(true)
            true
        }
        setOnDragListener { v: View?, event: DragEvent ->
            val local = event.localState as? DragItem ?: return@setOnDragListener false
            val item = local
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> {
                    dragging = item
                    return@setOnDragListener page == 1 || item.placement != null
                }

                DragEvent.ACTION_DRAG_LOCATION -> {
                    hoverX = max(0.0, min(3.0, (event.x / cellW()).toInt().toDouble())).toInt()
                    hoverY = rowAt(event.y)
                    overIcon = iconArea(event, hoverX, hoverY)
                    invalidate()
                    return@setOnDragListener true
                }

                DragEvent.ACTION_DROP -> {
                    val x = max(0.0, min(3.0, (event.x / cellW()).toInt().toDouble())).toInt()
                    val y = rowAt(event.y)
                    val ok = drop(item, x, y, iconArea(event, x, y))
                    if (!ok) Style.toast(activity, "That space is occupied")
                    run {
                        hoverY = -1
                        hoverX = hoverY
                    }
                    post { activity.renderLayout() }
                    return@setOnDragListener ok
                }

                DragEvent.ACTION_DRAG_EXITED -> {
                    run {
                        hoverY = -1
                        hoverX = hoverY
                    }
                    invalidate()
                    return@setOnDragListener true
                }

                DragEvent.ACTION_DRAG_ENDED -> {
                    run {
                        hoverY = -1
                        hoverX = hoverY
                    }
                    dragging = null
                    invalidate()
                    return@setOnDragListener true
                }

                else -> return@setOnDragListener true
            }
        }
    }

    private fun iconArea(event: DragEvent, x: Int, y: Int): Boolean {
        val across = event.x / cellW() - x
        val down = (event.y - topOf(y)) / cellH()
        return across in 0.22f..0.78f && down in 0.04f..0.85f
    }

    private fun drop(item: DragItem, x: Int, y: Int, centerDrop: Boolean): Boolean {
        val store = activity.store
        if (item.component != null && page == 1) {
            val target = store.icons.firstOrNull { it.page == page && it.x == x && it.y == y }
            if (target != null && target !== item.placement && centerDrop) {
                return store.group(item, target.component, target)
            }
            return store.placeShortcut(item, x, y)
        }
        val source = item.placement ?: return false
        if (source !is HomeStore.Stack) return store.move(source, page, x, y)
        val target = store.stackAt(page, x, y, source)
        val member = item.widgetId
        val left = x.coerceAtMost(HomeStore.COLS - source.w)
        return when {
            member != null && target != null -> store.moveMember(source, member, target)
            member != null -> store.detach(source, member, page, left, y)
            target != null -> store.combine(source, target)
            else -> store.move(source, page, left, y)
        }
    }

    fun topOf(row: Int): Float {
        if (row < 0) return 0f
        if (row < rowOffsets.size) return rowOffsets[row]
        val last = rowOffsets.size - 1
        return if (last < 0) row * cellH() else rowOffsets[last] + (row - last) * cellH()
    }

    fun rowAt(y: Float): Int {
        var row = 0
        while (row < rows && topOf(row + 1) <= y) {
            row++
        }
        return if (row == rows) {
            row + (max(0.0, (y - topOf(row)).toDouble()) / cellH()).toInt()
        } else {
            row
        }
    }

    private fun measureRows() {
        rowOffsets = FloatArray(rows + 1)
        val heights = FloatArray(rows)
        Arrays.fill(heights, cellH())
        if (page == 0) {
            for (p in activity.store.placements()) {
                if (p.page != page) continue
                if (p !is HomeStore.Stack) continue
                val stack = p
                if (stack.w != 4 || stack.ids.isEmpty() || Build.VERSION.SDK_INT < 31) continue
                if (!stack.autoSize || stack.maxHostHeightPx <= 0) continue
                val cap = (stack.maxHostHeightPx + Style.dp(activity, 8f)) / p.h.toFloat()
                for (row in p.y..<p.y + p.h) {
                    heights[row] = min(heights[row].toDouble(), cap.toDouble()).toFloat()
                }
            }
        }
        for (i in 0..<rows) {
            rowOffsets[i + 1] = rowOffsets[i] + heights[i]
        }
    }

    private fun horizontalInset(columns: Int): Int =
        Style.dp(activity, (if (page == 0 && columns == 4) 12 else 4).toFloat())

    fun bounds(x: Int, y: Int, w: Int, h: Int): Rect {
        val left = Math.round(x * cellW()) + horizontalInset(w)
        val top = Math.round(topOf(y)) + Style.dp(activity, 4f)
        return Rect(
            left,
            top,
            (left + max(1.0, (Math.round(gridWidth * w / 4f) - 2 * horizontalInset(w)).toDouble()))
                .toInt(),
            (
                top +
                    max(
                        1.0,
                        (Math.round(topOf(y + h) - topOf(y)) - Style.dp(activity, 8f)).toDouble()
                    )
                )
                .toInt()
        )
    }

    fun bounds(p: Placement): Rect = bounds(p.x, p.y, p.w, p.h)

    private fun tileFrame(p: Placement): Rect = bounds(p).apply {
        if (p is HomeStore.Stack && activity.editing) {
            // Include the overhanging half of the remove badge in Android's touch dispatch.
            val extra = Style.dp(activity, WidgetCorners.BADGE_RADIUS_DP)
            left -= extra
            top -= extra
        }
    }

    fun cellW(): Float = gridWidth / HomeStore.COLS.toFloat()

    fun cellH(): Float = max(
        1.0,
        min(
            (max(1.0, baseHeight.toDouble()) / HomeStore.HOME_ROWS.toFloat()).toDouble(),
            cellW().toDouble()
        )
    )
        .toFloat()

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        gridWidth = width
        val offered = MeasureSpec.getSize(h)
        if (page == 1 || baseHeight == 0) {
            baseHeight = max(Style.dp(activity, 480f).toDouble(), offered.toDouble()).toInt()
        }
        measureRows()
        val height =
            if (page == 1) {
                offered
            } else {
                maxOf(baseHeight, Math.round(topOf(rows)))
            }
        setMeasuredDimension(width, height)
        for (i in 0..<childCount) {
            val child = getChildAt(i)
            val p = child.tag as Placement
            val at = tileFrame(p)
            child.measure(
                MeasureSpec.makeMeasureSpec(at.width(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(at.height(), MeasureSpec.EXACTLY)
            )
        }
    }

    fun viewport(height: Int) {
        if (page == 0 && height > 0 && baseHeight != height) {
            baseHeight = height
            post { this.requestLayout() }
        }
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0..<childCount) {
            val child = getChildAt(i)
            val at = tileFrame(child.tag as Placement)
            child.layout(at.left, at.top, at.right, at.bottom)
        }
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        val drag = dragging ?: return
        if (hoverX < 0) return
        val source = drag.placement
        val width = source?.w ?: 1
        val height = source?.h ?: 1
        val left = hoverX.coerceAtMost(HomeStore.COLS - width)
        val target = (source as? HomeStore.Stack)?.let {
            activity.store.stackAt(page, hoverX, hoverY, it)
        }
        val free = activity.store.vacant(
            source.takeIf {
                drag.widgetId == null
            },
            page,
            left,
            hoverY,
            width,
            height
        )
        val rect = target?.let { bounds(it) } ?: bounds(left, hoverY, width, height)
        dropOutline.bounds = rect
        dropOutline.draw(c)
        val neighbor = activity.store.icons.firstOrNull {
            it !== source && it.page == page && it.x == left && it.y == hoverY
        }
        val appTarget = page == 1 && drag.component != null && neighbor != null
        val grouping = appTarget && overIcon
        val canGroup = grouping && activity.store.canGroup(drag, checkNotNull(neighbor).component)
        val canSwap = appTarget && !overIcon &&
            (source != null || activity.store.findFree(null, page, 1, 1) != null)
        val valid = target != null || free || canGroup || canSwap
        dropGlyph.color = if (valid) Style.INK else 0xffffb4ab.toInt()
        val glyph = when {
            canGroup -> "+"
            valid -> "✓"
            else -> "×"
        }
        c.drawText(
            glyph,
            rect.exactCenterX(),
            rect.exactCenterY() - (dropGlyph.ascent() + dropGlyph.descent()) / 2,
            dropGlyph
        )
    }

    /** Static widgets share vertical drags with the page. Interactive content keeps its gesture. */
    internal class WidgetScroll(a: HomeActivity, val grid: GridSurface) : ScrollView(a) {
        private var childGesture = false
        private var downX = 0f
        private var downY = 0f
        private val touchSlop = ViewConfiguration.get(a).scaledTouchSlop

        init {
            isFillViewport = true
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            addView(grid, LayoutParams(-1, -2))
            setOnLongClickListener { v: View? ->
                a.setEditing(true)
                true
            }
        }

        private var dragStep = 0
        private val scrollDuringDrag = object : Runnable {
            override fun run() {
                if (dragStep == 0 || !canScrollVertically(dragStep)) return
                scrollBy(0, dragStep)
                postOnAnimation(this)
            }
        }

        override fun dispatchDragEvent(event: DragEvent): Boolean {
            if (event.localState is DragItem) {
                val edge = Style.dp(context, 52f)
                val step = Style.dp(context, 8f)
                val next = when {
                    event.action != DragEvent.ACTION_DRAG_LOCATION -> 0
                    event.y < edge -> -step
                    event.y > height - edge -> step
                    else -> 0
                }
                if (dragStep != next) {
                    dragStep = next
                    removeCallbacks(scrollDuringDrag)
                    if (next != 0) postOnAnimation(scrollDuringDrag)
                }
            }
            return super.dispatchDragEvent(event)
        }

        private fun ownsWidgetGesture(view: View, x: Float, y: Float): Boolean {
            if (view is WidgetPanel.StackTouch && view.stack.ids.size > 1) return true
            if (
                view is SeekBar ||
                view.canScrollVertically(1) || view.canScrollVertically(-1) ||
                view.canScrollHorizontally(1) || view.canScrollHorizontally(-1)
            ) {
                return true
            }
            if (view is ViewGroup) {
                for (index in view.childCount - 1 downTo 0) {
                    val child = view.getChildAt(index)
                    val childX = x + view.scrollX - child.x
                    val childY = y + view.scrollY - child.y
                    if (
                        child.visibility == VISIBLE &&
                        childX >= 0 && childX < child.width &&
                        childY >= 0 && childY < child.height
                    ) {
                        return ownsWidgetGesture(child, childX, childY)
                    }
                }
            }
            return false
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.x
                    downY = e.y
                    childGesture = !grid.activity.editing &&
                        ownsWidgetGesture(grid, downX - grid.x, downY + scrollY - grid.y)
                }

                MotionEvent.ACTION_POINTER_DOWN -> childGesture = true

                MotionEvent.ACTION_MOVE -> {
                    val dx = abs(e.x - downX)
                    val dy = abs(e.y - downY)
                    if (dx > touchSlop && dx >= dy) childGesture = true
                }
            }
            return !childGesture && super.onInterceptTouchEvent(e)
        }

        // A provider list keeps its swipe even after it reaches the end of its content.
        override fun onStartNestedScroll(child: View, target: View, axes: Int): Boolean =
            !childGesture && super.onStartNestedScroll(child, target, axes)

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            super.onSizeChanged(w, h, ow, oh)
            grid.viewport(h)
        }
    }
}
