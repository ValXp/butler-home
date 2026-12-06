package dev.butlerhome.launcher

import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import dev.butlerhome.launcher.HomeActivity.DragItem

/** Replaces the edit toolbar for the lifetime of a local app drag. */
internal class AppDropTargets(private val home: HomeActivity) : LinearLayout(home) {
    private var active: DragItem? = null

    init {
        visibility = GONE
        addTarget("Hide", R.drawable.ic_hide, false)
        addTarget("Uninstall", R.drawable.ic_uninstall, true)
    }

    private fun addTarget(label: String, icon: Int, uninstall: Boolean) {
        val target = Style.row(home)
        target.gravity = Gravity.CENTER
        target.contentDescription = label
        target.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        target.background = home.glass.surface(28)
        val glyph = ImageView(home)
        glyph.setImageResource(icon)
        target.addView(glyph, LayoutParams(Style.dp(home, 23f), Style.dp(home, 23f)))
        val text = Style.title(home, label, 16)
        text.setPadding(Style.dp(home, 8f), 0, 0, 0)
        target.addView(text)
        target.setOnDragListener { view: View?, event: DragEvent ->
            if (active == null || event.localState !== active) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_ENTERED -> target.alpha = .65f
                DragEvent.ACTION_DRAG_EXITED -> target.alpha = 1f
                DragEvent.ACTION_DROP -> {
                    target.alpha = 1f
                    home.dropApp(active!!, uninstall)
                }

                DragEvent.ACTION_DRAG_ENDED -> finish()
            }
            true
        }
        val at = LayoutParams(0, -1, 1f)
        if (childCount > 0) at.leftMargin = Style.dp(home, 8f)
        addView(target, at)
    }

    fun show(item: DragItem?) {
        active = item
        visibility = VISIBLE
        home.syncEditBar()
    }

    fun finish() {
        if (active == null) return
        active = null
        for (i in 0..<childCount) {
            getChildAt(i).alpha = 1f
        }
        visibility = GONE
        home.syncEditBar()
    }
}
