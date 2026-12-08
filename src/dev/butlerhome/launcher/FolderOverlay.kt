package dev.butlerhome.launcher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** The grid stays in the home window so one Android drag can continue into the dock. */
internal class FolderOverlay(
    private val home: HomeActivity,
    private val key: String,
    private val folder: HomeStore.Folder,
    private val anchor: View,
    private val dismiss: (FolderOverlay) -> Unit
) : FrameLayout(home) {
    private val scrim = View(home)
    private val panel = FrameLayout(home)
    private val heading = Style.title(home, folder.name, 28)
    private val editor = EditText(home)
    private val strip = LinearLayout(home)
    private val dots = Style.row(home)
    private val pager = Pager(home)
    private val pages get() = strip.childCount
    private var edgeDirection = 0
    private var closing = false
    private val origin = IntArray(2)
    private val anchorWidth = anchor.width
    private val anchorHeight = anchor.height
    private val turnPage = object : Runnable {
        override fun run() {
            if (edgeDirection == 0) return
            val next = (pager.page + edgeDirection).coerceIn(0, pages - 1)
            if (next == pager.page) return
            pager.go(next, false)
            postDelayed(this, 650)
        }
    }

    init {
        anchor.getLocationOnScreen(origin)
        isFocusableInTouchMode = true
        scrim.setBackgroundColor(0x66000000)
        scrim.setOnClickListener { close() }
        scrim.contentDescription = "Close folder"
        addView(scrim, LayoutParams(-1, -1))
        panel.background = home.glass.surface(28)
        panel.isClickable = true
        panel.clipToOutline = true
        panel.contentDescription = "Folder grid"
        addView(panel, LayoutParams(1, 1, Gravity.CENTER))
        heading.gravity = Gravity.CENTER
        heading.maxLines = 1
        heading.ellipsize = TextUtils.TruncateAt.END
        heading.contentDescription = "Rename folder"
        heading.setOnClickListener { rename() }
        heading.setPadding(dp(12), 0, dp(12), 0)
        addView(heading, LayoutParams(-2, dp(52), Gravity.CENTER))
        editor.gravity = Gravity.CENTER
        editor.textSize = 28f
        editor.setTextColor(Style.ink(home, Style.INK))
        Style.legible(editor)
        editor.background = null
        editor.setSingleLine()
        editor.setSelectAllOnFocus(true)
        editor.contentDescription = "Folder name"
        editor.imeOptions = EditorInfo.IME_ACTION_DONE
        editor.visibility = GONE
        editor.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                finishRename()
                true
            } else {
                false
            }
        }
        addView(editor, LayoutParams(-1, dp(52), Gravity.CENTER))
        pager.isHorizontalScrollBarEnabled = false
        pager.overScrollMode = OVER_SCROLL_NEVER
        pager.addView(strip, LayoutParams(-2, -1))
        panel.addView(pager, LayoutParams(-1, -1))
        dots.gravity = Gravity.CENTER
        panel.addView(dots, LayoutParams(-1, dp(22), Gravity.BOTTOM))
        buildPages()
        setOnDragListener { _, event -> handleDrag(event) }
    }

    private fun dp(value: Int) = Style.dp(home, value.toFloat())

    private fun rename() {
        heading.visibility = INVISIBLE
        editor.visibility = VISIBLE
        editor.setText(folder.name)
        editor.requestFocus()
        editor.selectAll()
        home.getSystemService(
            InputMethodManager::class.java
        ).showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT)
    }

    fun finishRename(): Boolean {
        if (editor.visibility != VISIBLE) return false
        val name = editor.text.toString().trim().ifEmpty { "Folder" }
        if (folder.name != name) {
            folder.name = name
            home.store.save()
        }
        heading.text = name
        home.getSystemService(
            InputMethodManager::class.java
        ).hideSoftInputFromWindow(editor.windowToken, 0)
        requestFocus()
        editor.visibility = GONE
        heading.visibility = VISIBLE
        return true
    }

    private fun buildPages() {
        strip.removeAllViews()
        dots.removeAllViews()
        val chunks = folder.members.chunked(9)
        for ((page, members) in chunks.withIndex()) {
            val grid = Style.col(home)
            grid.clipChildren = false
            grid.clipToPadding = false
            grid.setPadding(dp(13), dp(18), dp(13), dp(if (chunks.size > 1) 24 else 18))
            strip.addView(grid, LinearLayout.LayoutParams(panel.layoutParams.width, -1))
            repeat(3) { rowIndex ->
                val row = Style.row(home)
                row.clipChildren = false
                row.clipToPadding = false
                grid.addView(row, LinearLayout.LayoutParams(-1, 0, 1f))
                repeat(3) { column ->
                    val key = members.getOrNull(rowIndex * 3 + column)
                    val cell = if (key == null) View(home) else appCell(key)
                    row.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
                }
            }
            if (chunks.size > 1) {
                val dot = Style.text(home, "●", 9, Style.INK)
                dot.gravity = Gravity.CENTER
                dot.contentDescription = "Folder page ${page + 1} of ${chunks.size}"
                dot.setOnClickListener { pager.go(page, true) }
                dots.addView(dot, LinearLayout.LayoutParams(dp(20), -1))
            }
        }
        updateDots()
    }

    private fun appCell(member: String): View {
        val app = home.app(member)
        val name = app?.let(home::label) ?: member.substringBefore('/')
        val cell = Style.col(home)
        cell.clipChildren = false
        cell.clipToPadding = false
        cell.gravity = Gravity.CENTER
        cell.contentDescription = home.shortcutDescription(name, member)
        cell.tag = member
        val image = ImageView(home)
        image.setImageDrawable(app?.let(home::icon) ?: home.defaultIcon())
        val iconSize = dp(46)
        cell.addView(
            home.attachNotificationBadge(image, member, iconSize, cell, name),
            LinearLayout.LayoutParams(iconSize, iconSize)
        )
        val label = Style.text(home, name, 12, Style.INK)
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        label.ellipsize = TextUtils.TruncateAt.END
        label.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        cell.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        cell.setOnClickListener {
            close(false)
            home.launch(app)
        }
        cell.setOnLongClickListener {
            finishRename()
            home.beginAppDrag(image, HomeStore.DragItem(member, null, folder = key))
        }
        return cell
    }

    private fun updateDots() {
        for (i in 0 until dots.childCount) {
            dots.getChildAt(i).alpha =
                if (i == pager.page) 1f else .4f
        }
    }

    private inner class Pager(context: Context) : HorizontalScrollView(context) {
        val page get() = if (width == 0) 0 else (scrollX.toFloat() / width).roundToInt()
        private var downX = 0f
        private var startPage = 0

        fun go(index: Int, animate: Boolean) {
            val x = index.coerceIn(0, (pages - 1).coerceAtLeast(0)) * width
            if (animate) smoothScrollTo(x, 0) else scrollTo(x, 0)
        }

        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                downX = event.x
                startPage = page
            }
            val handled = super.dispatchTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                val dx = downX - event.x
                val next = if (event.actionMasked == MotionEvent.ACTION_UP &&
                    abs(dx) > maxOf(width / 8, ViewConfiguration.get(context).scaledTouchSlop)
                ) {
                    startPage + if (dx > 0) 1 else -1
                } else {
                    page
                }
                go(next, true)
            }
            return handled
        }

        override fun fling(velocityX: Int) = Unit
        override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
            super.onScrollChanged(x, y, oldX, oldY)
            updateDots()
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val height = MeasureSpec.getSize(h)
        val side = minOf((width * .86f).roundToInt(), (height - dp(114)).coerceAtLeast(1), dp(420))
        if (panel.layoutParams.width != side) {
            heading.maxWidth = side
            editor.layoutParams.width = side
            panel.layoutParams.width = side
            panel.layoutParams.height = side
            for (i in 0 until pages) {
                strip.getChildAt(i).layoutParams.width = side
            }
        }
        heading.translationY = -side / 2f - dp(34)
        editor.translationY = heading.translationY
        super.onMeasure(w, h)
    }

    private val screenLocation = IntArray(2)

    private fun originX(): Float {
        getLocationOnScreen(screenLocation)
        return origin[0] - screenLocation[0] + anchorWidth / 2f - panel.left - panel.width / 2f
    }

    private fun originY(): Float {
        getLocationOnScreen(screenLocation)
        return origin[1] - screenLocation[1] + anchorHeight / 2f - panel.top - panel.height / 2f
    }

    fun open() {
        requestFocus()
        if (!ValueAnimator.areAnimatorsEnabled()) return
        panel.alpha = 0f
        scrim.alpha = 0f
        heading.alpha = 0f
        panel.addOnLayoutChangeListener(object : OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                l: Int,
                t: Int,
                r: Int,
                b: Int,
                ol: Int,
                ot: Int,
                or: Int,
                ob: Int
            ) {
                panel.removeOnLayoutChangeListener(this)
                if (closing) return
                panel.translationX = originX()
                panel.translationY = originY()
                panel.scaleX = anchorWidth.toFloat() / panel.width
                panel.scaleY = anchorHeight.toFloat() / panel.height
                panel.alpha = 1f
                panel.animate().scaleX(1f).scaleY(1f).translationX(0f).translationY(0f)
                    .setDuration(290).setInterpolator(PathInterpolator(.2f, .8f, .2f, 1f))
                    .setUpdateListener { panel.invalidate() }.start()
                scrim.animate().alpha(1f).setDuration(210).start()
                heading.animate().alpha(1f).setDuration(250).start()
            }
        })
    }

    fun close(animate: Boolean = true) {
        if (closing) return
        closing = true
        finishRename()
        removeCallbacks(turnPage)
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || panel.width == 0) {
            dismiss(this)
            return
        }
        panel.animate().cancel()
        val dx = originX()
        val dy = originY()
        val sx = anchorWidth.toFloat() / panel.width
        val sy = anchorHeight.toFloat() / panel.height
        scrim.animate().alpha(0f).setDuration(170).start()
        heading.animate().alpha(0f).setDuration(130).start()
        panel.animate().translationX(dx).translationY(dy).scaleX(sx).scaleY(sy)
            .setDuration(210).withEndAction { dismiss(this) }.start()
    }

    private fun handleDrag(event: DragEvent): Boolean {
        val item = event.localState as? HomeStore.DragItem ?: return false
        if (item.folder != key) return false
        val inside = Rect(
            panel.left,
            panel.top,
            panel.right,
            panel.bottom
        ).contains(event.x.toInt(), event.y.toInt())
        when (event.action) {
            DragEvent.ACTION_DRAG_LOCATION -> {
                if (!inside) {
                    close(false)
                    return true
                }
                val x = event.x - panel.left
                val direction = when {
                    x < dp(20) && pager.page > 0 -> -1
                    x > panel.width - dp(20) && pager.page < pages - 1 -> 1
                    else -> 0
                }
                if (direction != edgeDirection) {
                    removeCallbacks(turnPage)
                    edgeDirection = direction
                    if (direction != 0) postDelayed(turnPage, 450)
                }
            }

            DragEvent.ACTION_DROP -> {
                if (!inside) return false
                val grid = strip.getChildAt(pager.page) ?: return false
                val x = event.x - panel.left - grid.paddingLeft
                val y = event.y - panel.top - grid.paddingTop
                val width = panel.width - grid.paddingLeft - grid.paddingRight
                val col = (x * 3 / width).toInt().coerceIn(
                    0,
                    2
                )
                val height = panel.height - grid.paddingTop - grid.paddingBottom
                val row = (y * 3 / height).toInt().coerceIn(
                    0,
                    2
                )
                val member = item.component ?: return false
                val index = (pager.page * 9 + row * 3 + col).coerceAtMost(folder.members.lastIndex)
                if (folder.members.indexOf(member) != index && folder.members.remove(member)) {
                    folder.members.add(index, member)
                    home.store.save()
                    val current = pager.page
                    buildPages()
                    pager.post { pager.go(current, false) }
                }
            }

            DragEvent.ACTION_DRAG_ENDED, DragEvent.ACTION_DRAG_EXITED -> {
                removeCallbacks(turnPage)
                edgeDirection = 0
            }
        }
        return true
    }
}
