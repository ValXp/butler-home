package dev.butlerhome.launcher

import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import java.lang.ref.WeakReference
import java.util.Collections

/** Process-local artwork and labels. All access runs on the main thread. */
internal object HomeArtworkCache {
    private var initialized = false
    private var epoch = 0L
    private var snapshot: Snapshot? = null
    private val listeners = ArrayList<WeakReference<Runnable>>()
    private const val RESOURCE_CHANGES =
        ActivityInfo.CONFIG_ASSETS_PATHS or
            ActivityInfo.CONFIG_COLOR_MODE or
            ActivityInfo.CONFIG_DENSITY or
            ActivityInfo.CONFIG_FONT_SCALE or
            ActivityInfo.CONFIG_FONT_WEIGHT_ADJUSTMENT or
            ActivityInfo.CONFIG_GRAMMATICAL_GENDER or
            ActivityInfo.CONFIG_KEYBOARD or
            ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
            ActivityInfo.CONFIG_LAYOUT_DIRECTION or
            ActivityInfo.CONFIG_LOCALE or
            ActivityInfo.CONFIG_MCC or
            ActivityInfo.CONFIG_MNC or
            ActivityInfo.CONFIG_NAVIGATION or
            ActivityInfo.CONFIG_ORIENTATION or
            ActivityInfo.CONFIG_SCREEN_LAYOUT or
            ActivityInfo.CONFIG_SCREEN_SIZE or
            ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
            ActivityInfo.CONFIG_TOUCHSCREEN or
            ActivityInfo.CONFIG_UI_MODE

    class Snapshot {
        @JvmField val configuration: Configuration
        @JvmField val signature: String
        @JvmField val labels: Map<String, String>
        @JvmField val icons: Map<String, Drawable.ConstantState>

        constructor(
            configuration: Configuration,
            signature: String,
            labels: Map<String, String>,
            icons: Map<String, Drawable.ConstantState>,
        ) {
            this.configuration = Configuration(configuration)
            this.labels = Collections.unmodifiableMap(HashMap(labels))
            val ready = icons.filterValues { IconArtwork.reusable(it) }
            this.icons = Collections.unmodifiableMap(ready)
            // A missing or mutable icon requires another discovery pass.
            this.signature = if (ready.keys.containsAll(labels.keys)) signature else ""
        }

        constructor(previous: Snapshot, key: String, artwork: Drawable.ConstantState) {
            configuration = previous.configuration
            labels = previous.labels
            val ready = HashMap(previous.icons)
            if (IconArtwork.reusable(artwork)) ready[key] = artwork else ready.remove(key)
            icons = Collections.unmodifiableMap(ready)
            signature = if (ready.keys.containsAll(labels.keys)) previous.signature else ""
        }
    }

    @JvmStatic
    fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        val app = context.applicationContext
        val callback =
            object : LauncherApps.Callback() {
                override fun onPackageRemoved(name: String, user: UserHandle) = changed()

                override fun onPackageAdded(name: String, user: UserHandle) = changed()

                override fun onPackageChanged(name: String, user: UserHandle) = changed()

                override fun onPackagesAvailable(
                    names: Array<String>,
                    user: UserHandle,
                    replacing: Boolean,
                ) = changed()

                override fun onPackagesUnavailable(
                    names: Array<String>,
                    user: UserHandle,
                    replacing: Boolean,
                ) = changed()

                override fun onPackagesSuspended(names: Array<String>, user: UserHandle) = changed()

                override fun onPackagesUnsuspended(names: Array<String>, user: UserHandle) =
                    changed()
            }
        app.getSystemService(LauncherApps::class.java)!!.registerCallback(
            callback,
            Handler(Looper.getMainLooper()),
        )
        app.registerComponentCallbacks(
            object : ComponentCallbacks {
                override fun onConfigurationChanged(newConfig: Configuration) = changed()

                override fun onLowMemory() = invalidate()
            }
        )
    }

    @JvmStatic fun epoch() = epoch

    @JvmStatic
    fun invalidate() {
        epoch++
        snapshot = null
    }

    @JvmStatic
    fun subscribe(listener: Runnable) {
        listeners.add(WeakReference(listener))
    }

    @JvmStatic
    fun unsubscribe(listener: Runnable) {
        listeners.removeIf { it.get() == null || it.get() === listener }
    }

    private fun changed() {
        invalidate()
        listeners.removeIf { it.get() == null }
        for (reference in ArrayList(listeners)) {
            reference.get()?.run()
        }
    }

    @JvmStatic
    fun get(resources: Resources): Snapshot? =
        snapshot?.takeIf {
            (it.configuration.diff(resources.configuration) and RESOURCE_CHANGES) == 0
        }

    @JvmStatic
    fun publish(expectedEpoch: Long, ready: Snapshot) {
        if (expectedEpoch == epoch) snapshot = ready
    }

    @JvmStatic
    fun update(
        resources: Resources,
        expectedEpoch: Long,
        key: String,
        artwork: Drawable.ConstantState,
    ) {
        if (expectedEpoch != epoch) return
        val current = get(resources) ?: return
        snapshot = Snapshot(current, key, artwork)
    }
}
