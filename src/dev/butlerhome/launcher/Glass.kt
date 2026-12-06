package dev.butlerhome.launcher

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowManager
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.function.Consumer

/** Owns the launcher surfaces and keeps them in sync with the current material settings. */
internal class Glass(private val context: Context) {
    private val prefs = HomeSettings.preferences(context, "appearance")
    private val surfaces = ArrayList<WeakReference<LiquidGlass>>()
    private val windows = ArrayList<WindowMaterial>()
    private val imageWorker = Executors.newSingleThreadExecutor()
    var tuning = GlassTuning { prefs.getInt(it.key, it.initial) }
        private set

    private val frost
        get() = tuning[GlassControl.FROST]

    private val curvature
        get() = tuning[GlassControl.CURVATURE]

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
    }

    fun close() {
        backdropGeneration++
        imageWorker.shutdownNow()
        backdrop = null
    }

    fun curvature() = curvature

    fun frost() = frost

    fun hasBackdrop() = backdrop != null

    private fun editor() =
        prefs.edit().also { editor ->
            for (control in GlassControl.entries) editor.putInt(control.key, tuning[control])
        }

    fun persist() = editor().commit()

    fun adjust(control: GlassControl, value: Int) {
        if (tuning[control] == value) return
        applyTuning(GlassTuning { if (it == control) value else tuning[it] })
    }

    fun reset() = applyTuning(GlassTuning())

    private fun applyTuning(value: GlassTuning) {
        val frostChanged = frost != value[GlassControl.FROST]
        tuning = value
        editor().apply()
        updateSurfaces {
            it.tune(value)
            (it.callback as? View)?.invalidateOutline()
            it.curvature(curvature)
            if (frostChanged) it.material(frost, false)
        }
        if (frostChanged) windows.forEach { it.update() }
    }

    private inline fun updateSurfaces(update: (LiquidGlass) -> Unit) {
        val refs = surfaces.iterator()
        while (refs.hasNext()) {
            val surface = refs.next().get()
            if (surface == null) refs.remove() else update(surface)
        }
    }

    fun setCurvature(value: Int) = adjust(GlassControl.CURVATURE, value)

    fun surface(radius: Int, opacityControl: GlassControl = GlassControl.DOCK_OPACITY): LiquidGlass {
        surfaces.removeIf { it.get() == null }
        return LiquidGlass(context, radius, opacityControl).also {
            it.tune(tuning)
            it.material(frost, false)
            it.curvature(curvature)
            it.backdrop(backdrop, backdropW, backdropH)
            surfaces.add(WeakReference(it))
        }
    }

    fun setFrost(value: Int) = adjust(GlassControl.FROST, value)

    fun dialogSurface() = surface(28, GlassControl.DRAWER_OPACITY).apply { darkenForText = true }

    fun prepare(dialog: AlertDialog) {
        dialog.create()
        val window = checkNotNull(dialog.window)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        val content = window.findViewById<android.view.ViewGroup>(android.R.id.content)
        for (name in listOf("parentPanel", "topPanel", "contentPanel", "customPanel", "buttonPanel", "custom")) {
            val id = context.resources.getIdentifier(name, "id", "android")
            if (id != 0) window.findViewById<View>(id)?.background = null
        }
        val material = dialogSurface()
        content.background = material
        content.clipToOutline = true
        WindowMaterial(window, material)
        for (id in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
            dialog.getButton(id)?.apply {
                backgroundTintList = null
                background = Style.feedback()
                setTextColor(Style.INK)
                Style.legible(this)
            }
        }
    }

    inner class WindowMaterial(
        private val window: Window,
        private val background: LiquidGlass,
    ) : View.OnAttachStateChangeListener {
        private val manager = context.getSystemService(WindowManager::class.java)!!
        private var blur = false
        private var registered = false
        private val blurChanged =
            Consumer<Boolean> { enabled ->
                blur = enabled
                update()
            }

        init {
            window.decorView.addOnAttachStateChangeListener(this)
            update()
        }

        override fun onViewAttachedToWindow(view: View) {
            windows.add(this)
            if (Build.VERSION.SDK_INT >= 31) {
                blur = manager.isCrossWindowBlurEnabled
                manager.addCrossWindowBlurEnabledListener(context.mainExecutor, blurChanged)
                registered = true
            }
            update()
        }

        override fun onViewDetachedFromWindow(view: View) {
            windows.remove(this)
            if (Build.VERSION.SDK_INT >= 31 && registered) {
                manager.removeCrossWindowBlurEnabledListener(blurChanged)
                registered = false
            }
        }

        fun update() {
            val radius = if (frost == 0) 0 else Math.round(8 + frost * .8f).coerceAtMost(100)
            val active = blur && radius > 0
            background.material(frost, active)
            if (Build.VERSION.SDK_INT >= 31) {
                window.setBackgroundBlurRadius(if (active) radius else 0)
            }
            window.setDimAmount(if (active) .16f else .24f)
            if (!ValueAnimator.areAnimatorsEnabled()) window.setWindowAnimations(0)
        }
    }

    class Builder(activity: HomeActivity) : AlertDialog.Builder(activity, R.style.GlassDialog) {
        private val glass = activity.glass

        override fun create(): AlertDialog = super.create().also { glass.prepare(it) }
    }

    companion object {
        const val DEFAULT_CURVATURE = 35
    }
}
