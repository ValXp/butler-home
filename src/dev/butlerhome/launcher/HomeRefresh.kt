package dev.butlerhome.launcher

import android.app.Activity
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.View

/** Requests a higher refresh rate during motion and releases it once the launcher is idle. */
internal class HomeRefresh(activity: Activity, vararg movingViews: View) {
    private val window = activity.window
    private val main = Handler(Looper.getMainLooper())
    private val rate = preferredRate(activity.display)
    private var active = false
    private var requested = false
    private var until = 0L

    private val release =
        object : Runnable {
            override fun run() {
                val remaining = until - SystemClock.uptimeMillis()
                if (active && remaining > 0) {
                    main.postDelayed(this, remaining)
                } else {
                    requestRate(false)
                }
            }
        }

    init {
        // ViewGroup votes do not propagate. Each moving surface votes for its own draws.
        if (Build.VERSION.SDK_INT >= 35) {
            for (view in movingViews) {
                view.requestedFrameRate = rate
            }
        }
    }

    fun resume() {
        active = true
        motion(500)
    }

    fun pause() {
        active = false
        until = 0
        main.removeCallbacks(release)
        requestRate(false)
    }

    fun motion(tailMs: Long) {
        if (!active || rate <= 0f) return
        until = maxOf(until, SystemClock.uptimeMillis() + tailMs)
        if (!requested) {
            requestRate(true)
            main.postDelayed(release, tailMs)
        }
    }

    private fun requestRate(enabled: Boolean) {
        if (requested == enabled) return
        requested = enabled
        val params = window.attributes
        params.preferredRefreshRate = if (enabled) rate else 0f
        window.attributes = params
    }

    companion object {
        @JvmStatic
        fun preferredRate(display: Display?): Float {
            if (Build.VERSION.SDK_INT >= 34) return 120f
            if (display == null) return 0f
            val current = display.mode
            var best = 0f
            for (mode in display.supportedModes) {
                if (
                    mode.physicalWidth == current.physicalWidth &&
                        mode.physicalHeight == current.physicalHeight &&
                        mode.refreshRate <= 120.5f &&
                        mode.refreshRate > best
                ) {
                    best = mode.refreshRate
                }
            }
            return best
        }
    }
}
