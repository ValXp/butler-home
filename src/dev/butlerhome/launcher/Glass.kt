package dev.butlerhome.launcher

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/** Owns the launcher surfaces and keeps them in sync with the current material settings. */
internal class Glass(private val context: Context) {
    private val prefs = HomeSettings.preferences(context, "appearance")
    private val surfaces = ArrayList<WeakReference<LiquidGlass>>()
    private val imageWorker = Executors.newSingleThreadExecutor()
    var level = GlassAppearance.saved(prefs.all)
        private set
    private var dark = Style.isDark(context)
    private var tuning = GlassAppearance.tuning(level, dark)
    private val dialogs = ArrayList<WeakReference<View>>()

    private var backdrop: LensImage? = null
    private var backdropW = 0
    private var backdropH = 0
    private var backdropGeneration = 0

    fun backdrop(image: Bitmap?, width: Int, height: Int) {
        val ticket = ++backdropGeneration
        backdropW = width
        backdropH = height
        if (image == null) {
            applyBackdrop(null)
            return
        }
        imageWorker.execute {
            val prepared = LensImage.prepare(image, context.resources.displayMetrics.density, width)
            context.mainExecutor.execute {
                if (ticket == backdropGeneration) applyBackdrop(prepared)
            }
        }
    }

    fun fadeFrom(old: LensImage?, progress: Float) {
        for (reference in surfaces) {
            reference.get()?.fadeFrom(old, progress)
        }
    }

    fun preparedBackdrop(image: LensImage?, width: Int, height: Int) {
        backdropGeneration++
        backdropW = width
        backdropH = height
        applyBackdrop(image)
    }

    private fun applyBackdrop(image: LensImage?) {
        backdrop = image
        for (reference in surfaces) {
            reference.get()?.backdrop(image, backdropW, backdropH)
        }
        syncAdaptiveInk(null)
    }

    fun close() {
        backdropGeneration++
        imageWorker.shutdownNow()
        backdrop = null
    }

    fun hasBackdrop() = backdrop != null

    fun setTintLevel(value: Int) {
        val next = value.coerceIn(0, 100)
        if (level == next) return
        level = next
        applyTuning(GlassAppearance.tuning(level, dark))
        prefs.edit().putInt(GlassAppearance.KEY, level).apply()
        syncAdaptiveInk(null)
    }

    fun updateAppearance(root: View) {
        val next = Style.isDark(context)
        val themeChanged = next != dark
        dark = next
        if (themeChanged) applyTuning(GlassAppearance.tuning(level, dark))
        if (syncAdaptiveInk(root) || themeChanged) {
            refreshInkTrees(root)
        }
    }

    private fun syncAdaptiveInk(root: View?): Boolean {
        val tintFraction = tuning.fraction(GlassControl.TINT)
        val luma = backdrop?.averageLuma ?: 0.5f
        val effectiveLuma = luma * (1f - tintFraction) + tintFraction
        val preferLight = !dark && effectiveLuma < 0.46f
        if (Style.lightInkOnClear == preferLight) return false
        Style.lightInkOnClear = preferLight
        refreshInkTrees(root)
        return true
    }

    private fun refreshInkTrees(root: View?) {
        val target = root ?: (context as? android.app.Activity)?.window?.decorView
        if (target != null) Style.refreshInk(target)
        dialogs.removeIf { it.get() == null }
        for (dialog in dialogs) {
            dialog.get()?.let { Style.refreshInk(it) }
        }
    }

    private fun applyTuning(value: GlassTuning) {
        tuning = value
        updateSurfaces {
            it.tune(value)
            (it.callback as? View)?.invalidateOutline()
        }
    }

    private inline fun updateSurfaces(update: (LiquidGlass) -> Unit) {
        val refs = surfaces.iterator()
        while (refs.hasNext()) {
            val surface = refs.next().get()
            if (surface == null) refs.remove() else update(surface)
        }
    }

    fun surface(radius: Int): LiquidGlass {
        surfaces.removeIf { it.get() == null }
        return LiquidGlass(context, radius).also {
            it.tune(tuning)
            it.backdrop(backdrop, backdropW, backdropH)
            surfaces.add(WeakReference(it))
        }
    }

    fun stylePanel(content: View, radius: Int) {
        dialogs.removeIf { it.get() == null }
        dialogs.add(WeakReference(content))
        content.background = surface(radius)
        content.clipToOutline = true
    }

    fun prepare(dialog: AlertDialog) {
        dialog.create()
        val window = checkNotNull(dialog.window)
        window.setBackgroundDrawable(
            android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        )
        val content = window.findViewById<android.view.ViewGroup>(android.R.id.content)
        for (name in listOf(
            "parentPanel",
            "topPanel",
            "contentPanel",
            "customPanel",
            "buttonPanel",
            "custom"
        )) {
            val id = context.resources.getIdentifier(name, "id", "android")
            if (id != 0) window.findViewById<View>(id)?.background = null
        }
        stylePanel(content, 28)
        window.setDimAmount(.18f)
        if (!ValueAnimator.areAnimatorsEnabled()) window.setWindowAnimations(0)
        val buttonPad = Style.dp(context, 16f)
        val buttonGap = Style.dp(context, 8f)
        for (id in listOf(
            AlertDialog.BUTTON_POSITIVE,
            AlertDialog.BUTTON_NEGATIVE,
            AlertDialog.BUTTON_NEUTRAL
        )) {
            dialog.getButton(id)?.apply {
                backgroundTintList = null
                background = Style.feedback()
                setTextColor(Style.ink(context, Style.INK))
                setPadding(buttonPad, paddingTop, buttonPad, paddingBottom)
                (layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { params ->
                    params.marginStart = buttonGap
                    params.marginEnd = buttonGap
                    layoutParams = params
                }
                Style.legible(this)
            }
        }
    }

    class Builder(activity: HomeActivity) : AlertDialog.Builder(activity, R.style.GlassDialog) {
        private val glass = activity.glass

        override fun create(): AlertDialog = super.create().also { glass.prepare(it) }
    }
}
