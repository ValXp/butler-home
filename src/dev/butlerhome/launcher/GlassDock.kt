package dev.butlerhome.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.max
import kotlin.math.min

/**
 * One permanently attached scene layer: page/drawer clipping and dock share a frame. No floating
 * window, reparenting, independent surface transaction or window attach flash.
 */
internal class GlassDock(
    private val activity: HomeActivity,
    private val content: View,
    host: FrameLayout,
) {
    private var lastHeight = -1
    private var lastWidth = -1
    private var corner = 0
    private var leaving = false
    private var pending: Boolean
    private var entrance: ValueAnimator? = null
    private val origin = IntArray(2)
    private var lastX = Int.MIN_VALUE
    private var lastY = Int.MIN_VALUE
    @JvmField var entranceCount: Int = 0

    init {
        content.outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(
                        0,
                        0,
                        v.width,
                        v.height,
                        Style.dp(activity, corner.toFloat()).toFloat(),
                    )
                }
            }
        content.clipToOutline = true
        pending = activity.store.prefs.getBoolean("dockReturnPending", false)
        if (pending) content.alpha = if (ValueAnimator.areAnimatorsEnabled()) RETURN_ALPHA else 1f
        host.addView(content)
        host.viewTreeObserver.addOnPreDrawListener {
            if (pending && content.visibility == View.VISIBLE && content.width > 0) returned()
            true
        }
    }

    fun leaving() {
        leaving = true
    }

    fun prepareReturn() {
        if (entrance == null && activity.store.prefs.getBoolean("dockReturnPending", false)) {
            pending = true
            content.alpha = if (ValueAnimator.areAnimatorsEnabled()) RETURN_ALPHA else 1f
        }
    }

    fun interactive(): Boolean {
        return !pending && content.visibility == View.VISIBLE && content.alpha > 0
    }

    fun returned() {
        if (!pending) return
        pending = false
        leaving = false
        activity.store.prefs.edit().putBoolean("dockReturnPending", false).apply()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            content.alpha = 1f
            return
        }
        entrance?.cancel()
        // Start on the first available draw, including while window focus is delayed.
        // The primed layer is already visible; content never waits at zero alpha.
        entrance = ValueAnimator.ofFloat(content.alpha, 1f)
        val run = entrance
        entranceCount++
        run!!.setDuration(150)
        run.interpolator = PathInterpolator(.2f, .65f, .25f, 1f)
        run.addUpdateListener { a: ValueAnimator -> content.alpha = a.animatedValue as Float }
        run.addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) {
                    if (entrance === run) {
                        entrance = null
                        content.alpha = 1f
                    }
                }
            }
        )
        run.start()
    }

    fun position(visible: Boolean, width: Int, height: Int) {
        if (pending) content.alpha = if (ValueAnimator.areAnimatorsEnabled()) RETURN_ALPHA else 1f
        content.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        if (height != lastHeight) {
            corner = Math.round(height * .42f)
            content.background = activity.glass.surface(corner, LiquidGlass.DOCK)
            content.invalidateOutline()
        }
        if (width != lastWidth || height != lastHeight) {
            lastWidth = width
            lastHeight = height
            val at =
                FrameLayout.LayoutParams(
                    width,
                    Style.dp(activity, height.toFloat()),
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
                )
            at.bottomMargin = Style.dp(activity, 8f)
            content.layoutParams = at
        }
        // Translation can otherwise reuse a recorded shader with its previous screen origin.
        // Page input/settling drives this invalidation; there is no idle animation loop.
        if (visible && content.background != null) {
            content.getLocationOnScreen(origin)
            if (origin[0] != lastX || origin[1] != lastY) {
                lastX = origin[0]
                lastY = origin[1]
                content.background.invalidateSelf()
            }
        }
    }

    fun hide() {
        content.visibility = View.INVISIBLE
        if (entrance != null) {
            val run = checkNotNull(entrance)
            entrance = null
            run.cancel()
        }
        pending = pending || leaving
        leaving = false
        activity.store.prefs.edit().putBoolean("dockReturnPending", pending).apply()
        content.alpha = if (pending && ValueAnimator.areAnimatorsEnabled()) RETURN_ALPHA else 1f
    }

    companion object {
        private const val RETURN_ALPHA = .65f
        const val MIN_TAP_TARGET_DP: Int = 48
        const val SIDE_MARGIN_DP: Int = 14
        const val DEFAULT_SIZE_PERCENT: Int = 130

        @JvmStatic
        fun height(c: Context, percent: Int): Int {
            val width = c.resources.configuration.screenWidthDp - 2 * SIDE_MARGIN_DP
            val compact =
                Math.round(
                    max(MIN_TAP_TARGET_DP.toDouble(), min(60.0, (width * .135f).toDouble()))
                        .toFloat()
                )
            return Math.round(compact * percent / 100f)
        }
    }
}
