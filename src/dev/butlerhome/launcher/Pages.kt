package dev.butlerhome.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.HorizontalScrollView
import android.widget.Scroller
import android.widget.SeekBar
import kotlin.math.abs

/** Widget page at left, stationary home, and a right-hand overlay drawer. */
internal class Pages(c: Context) : ViewGroup(c) {
    @JvmField var page: Int = 1
    private var downX = 0f
    private var downY = 0f
    private var origin = 0
    private var dragging = false
    private var blocked = false
    private var outside = false
    private var drawerTop = 0
    private var firstGesturePage = 0
    private var drawerKeyboard = false
    private val scroller: Scroller
    private val slop: Int
    private var homeBottom = 0
    private var lastWidth = 0
    private var keyboardInset = 0
    private var velocity: VelocityTracker? = null

    @JvmField var changed: Runnable = Runnable { Unit }

    @JvmField var scrolled: Runnable = Runnable { Unit }

    init {
        isChildrenDrawingOrderEnabled = true
        scroller = Scroller(c, PathInterpolator(.2f, .8f, .2f, 1f))
        slop = ViewConfiguration.get(c).scaledTouchSlop
    }

    fun drawerWidth() = drawerWidth(width)

    private fun drawerWidth(measured: Int) =
        minOf(Style.dp(context, 240f), Math.round(measured * .56f))

    fun drawerProgress(): Float = if (width == 0) {
        0f
    } else {
        ((scrollX - width) / width.toFloat()).coerceIn(0f, 1f)
    }

    private fun physical(scroll: Float): Float {
        val w = width.toFloat()
        return if (scroll <= w) {
            scroll
        } else {
            w + (scroll - w) * drawerWidth() / w.coerceAtLeast(1f)
        }
    }

    private fun logical(position: Float): Float {
        val w = width.toFloat()
        return if (position <= w) {
            position
        } else {
            w + (position - w) * w / drawerWidth().coerceAtLeast(1)
        }
    }

    fun show(p: Int, animate: Boolean) {
        page = p.coerceIn(0, 2)
        val dest = page * width
        scroller.abortAnimation()
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            scroller.startScroll(scrollX, 0, dest - scrollX, 0, 240)
            postInvalidateOnAnimation()
        } else {
            scrollTo(dest, 0)
        }
        changed.run()
    }

    // Let the bottom of the glass enter the transparent gesture inset. The other
    // pages keep the full system inset, including when the keyboard is visible.
    private var dockExtension = 0

    fun gestureExtension(pixels: Int) {
        if (pixels == dockExtension) return
        dockExtension = pixels
        val params = layoutParams as android.widget.FrameLayout.LayoutParams
        params.bottomMargin = -pixels
        layoutParams = params
    }

    fun keyboardInset(pixels: Int) {
        val before = drawerKeyboard
        if (pixels == 0) {
            drawerKeyboard = false
        } else if (page == 2) {
            drawerKeyboard = true
        }
        if (keyboardInset == pixels && before == drawerKeyboard) return
        keyboardInset = pixels
        requestLayout()
        transforms()
    }

    fun widgetKeyboard() {
        if (drawerKeyboard) {
            drawerKeyboard = false
            requestLayout()
        }
    }

    fun homeBottom(pixels: Int) {
        if (homeBottom != pixels) {
            homeBottom = pixels
            requestLayout()
        }
    }

    private fun transforms() {
        if (childCount < 3) return
        val displacement = (scrollX - width).coerceAtLeast(0)
        val home = getChildAt(1)
        home.translationX = displacement.toFloat()
        getChildAt(2).translationX =
            displacement * (1 - drawerWidth() / width.coerceAtLeast(1).toFloat())
        // Transparent drawer stays above the stationary home and dock for touch.
        home.clipBounds = null
        if (childCount > 3) {
            val dock = getChildAt(3)
            dock.translationX = displacement.toFloat()
            dock.translationY = keyboardInset.toFloat()
            dock.clipBounds = null
        }
    }

    override fun getChildDrawingOrder(count: Int, position: Int): Int {
        if (count == 4) {
            if (position == 2) return 3
            if (position == 3) return 2
        }
        return position
    }

    override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
        super.onScrollChanged(x, y, oldX, oldY)
        transforms()
        scrolled.run()
    }

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        val width = measuredWidth
        val height = (measuredHeight - dockExtension).coerceAtLeast(0)
        // The keyboard already covers part (or all) of the reserved dock area.
        val drawerBottom = (homeBottom - keyboardInset).coerceAtLeast(0)
        // Align the panel with the former start of the lower alphabet rail.
        // When the keyboard or a short window needs that space, keep results reachable.
        val edge = Style.dp(context, 8f)
        val available = (height - drawerBottom).coerceAtLeast(0)
        val normalTop = edge + (height - Style.dp(context, 74f)).coerceAtLeast(0) / 3
        drawerTop =
            minOf(
                if (keyboardInset > 0) edge else normalTop,
                (available - Style.dp(context, 300f)).coerceAtLeast(0)
            )
        for (i in 0 until childCount) {
            val childWidth = if (i == 2) drawerWidth(width) else width
            val bottom = if (i == 1) {
                homeBottom
            } else if (i == 2) {
                drawerBottom + drawerTop
            } else {
                0
            }
            // Search owns this keyboard through its closing transition. Hidden
            // provider pages keep their natural size; native widget editors still resize.
            val childHeight = height + (if (drawerKeyboard && i < 2) keyboardInset else 0)
            getChildAt(i)
                .measure(
                    MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(
                        if (i == 3) homeBottom else (childHeight - bottom).coerceAtLeast(1),
                        MeasureSpec.EXACTLY
                    )
                )
        }
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        for (i in 0..<childCount) {
            val child = getChildAt(i)
            val left = (if (i == 3) 1 else i) * w
            val top = when (i) {
                2 -> drawerTop
                3 -> height - homeBottom
                else -> 0
            }
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }
        if (lastWidth != w) {
            lastWidth = w
            scroller.abortAnimation()
            scrollTo(page * w, 0)
        }
        transforms()
    }

    private fun widgetAt(v: View, x: Float, y: Float): Boolean {
        if (
            v is SeekBar ||
            v is HorizontalScrollView ||
            v.canScrollHorizontally(1) ||
            v.canScrollHorizontally(-1)
        ) {
            return true
        }
        if (v is ViewGroup) {
            val g = v
            for (i in g.childCount - 1 downTo 0) {
                val index = if (g === this) getChildDrawingOrder(g.getChildCount(), i) else i
                val child = g.getChildAt(index)
                val cx = x + g.scrollX - child.x
                val cy = y + g.scrollY - child.y
                if (
                    child.visibility == VISIBLE &&
                    cx >= 0 &&
                    cy >= 0 &&
                    cx < child.width &&
                    cy < child.height
                ) {
                    val owns = widgetAt(child, cx, cy)
                    if (owns || child.isClickable) return owns
                }
            }
        }
        return false
    }

    private fun down(e: MotionEvent) {
        downX = e.x
        downY = e.y
        origin = scrollX
        firstGesturePage = -1
        dragging = false
        blocked = widgetAt(this, downX, downY)
        outside =
            drawerProgress() > 0 &&
            (
                downX < width - drawerWidth() * drawerProgress() ||
                    downY < getChildAt(2).top ||
                    downY >= getChildAt(2).bottom
                )
        scroller.abortAnimation()
        velocity?.recycle()
        velocity = VelocityTracker.obtain()
        velocity!!.addMovement(e)
    }

    private fun beginSwipe(dx: Float) {
        if (!dragging) {
            // Even when catching a settling page, one touch owns just the visible pair.
            firstGesturePage = if (origin < width || (origin == width && dx > 0)) 0 else 1
            dragging = true
        }
    }

    private fun swipeScroll(position: Float): Int = Math.round(logical(position))
        .coerceIn(firstGesturePage * width, (firstGesturePage + 1) * width)

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            down(e)
            return outside
        }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && !blocked) {
            val dx = e.x - downX
            val dy = e.y - downY
            if (abs(dy) > slop && abs(dy) > abs(dx)) {
                blocked = true
                return false
            }
            if (abs(dx) > slop && abs(dx) > abs(dy) * 1.4f) {
                beginSwipe(dx)
                return true
            }
        }
        return dragging
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            down(e)
            return true
        }
        velocity?.addMovement(e)
        if (action == MotionEvent.ACTION_MOVE) {
            val dx = e.x - downX
            val dy = e.y - downY
            if (!dragging && abs(dy) > slop && abs(dy) > abs(dx)) {
                blocked = true
            }
            if (!blocked && (dragging || (abs(dx) > slop && abs(dx) > abs(dy) * 1.4f))) {
                beginSwipe(dx)
                scrollTo(swipeScroll(physical(origin.toFloat()) - dx), 0)
            }
            return true
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            var next = page
            if (action == MotionEvent.ACTION_UP) {
                if (dragging) {
                    var vx = 0f
                    if (velocity != null) {
                        velocity!!.computeCurrentVelocity(1000)
                        vx = velocity!!.xVelocity
                    }
                    val projected = swipeScroll(physical(scrollX.toFloat()) - vx * .16f)
                    next = Math.round(projected / width.coerceAtLeast(1).toFloat())
                } else if (outside) {
                    next = 1
                }
            }
            dragging = false
            if (velocity != null) {
                velocity!!.recycle()
                velocity = null
            }
            show(next, true)
            performClick()
            return true
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            postInvalidateOnAnimation()
        }
    }

    override fun onDetachedFromWindow() {
        scroller.abortAnimation()
        if (velocity != null) {
            velocity!!.recycle()
            velocity = null
        }
        super.onDetachedFromWindow()
    }
}
