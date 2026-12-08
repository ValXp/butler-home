package dev.butlerhome.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** Discovers installed Android icon packs, parses appfilter.xml, and renders themed icons. */
internal object IconPack {
    private val THEME_ACTIONS =
        listOf(
            "org.adw.launcher.THEMES",
            "org.adw.launcher.icons.ACTION_PICK_ICON",
            "com.novalauncher.THEME",
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.teslacoilsw.launcher.THEME",
            "com.dlto.atom.launcher.THEME",
            "com.fede.launcher.THEME_ICONPACK",
            "com.lge.launcher2.THEME",
            "ginlemon.smartlauncher.THEMES",
            "com.sonymobile.home.ICON_PACK",
            "com.phonemetra.turbo.launcher.icons.ACTION_PICK_ICON",
            "ch.deletescape.lawnchair.ICONPACK",
            "net.oneplus.launcher.icons.ACTION_PICK_ICON"
        )

    private val cacheLock = Any()
    private var cachedPack: LoadedPack? = null

    class Entry(val packageName: String, val label: String, val icon: Drawable)

    class LoadedPack(
        val packageName: String,
        val sourceDir: String,
        val filter: IconPackFilter,
        private val packResources: Resources
    ) {
        private val drawableIds = ConcurrentHashMap<String, Int>()
        private val maskCache = ConcurrentHashMap<String, Bitmap>()

        fun loadIcon(
            context: Context,
            component: ComponentName,
            fallback: () -> Drawable,
            sizePx: Int,
            dayOfMonth: Int
        ): Drawable? {
            val density = context.resources.displayMetrics.densityDpi
            val candidates =
                filter.drawableCandidates(component.packageName, component.className, dayOfMonth)
            for (name in candidates) {
                val drawable = loadDrawable(name, density)
                if (drawable != null) {
                    return drawable
                }
            }
            if (!filter.hasMasking) return null
            val key =
                IconPackFilter.componentKey(component.packageName, component.className)
                    ?: component.flattenToString()
            return renderMasked(context, fallback(), key, sizePx, density)
        }

        private fun drawableId(name: String): Int = drawableIds.computeIfAbsent(name) { key ->
            packResources.getIdentifier(key, "drawable", packageName)
        }

        private fun loadDrawable(name: String, density: Int): Drawable? {
            val id = drawableId(name)
            if (id == 0) return null
            return try {
                packResources.getDrawableForDensity(id, density, null)
                    ?: packResources.getDrawable(id, null)
            } catch (e: RuntimeException) {
                Log.w("ButlerHome", "Icon pack drawable failed: $packageName/$name", e)
                null
            }
        }

        private fun maskBitmap(name: String, sizePx: Int, density: Int): Bitmap? {
            val cacheKey = "$sizePx:$name"
            maskCache[cacheKey]?.let { return it }
            val drawable = loadDrawable(name, density) ?: return null
            val bitmap = rasterizeToSize(drawable, sizePx)
            maskCache.putIfAbsent(cacheKey, bitmap)
            return maskCache[cacheKey] ?: bitmap
        }

        private fun renderMasked(
            context: Context,
            original: Drawable,
            key: String,
            sizePx: Int,
            density: Int
        ): Drawable? {
            if (sizePx <= 0) return null
            val backName =
                if (filter.iconBacks.isNotEmpty()) {
                    val index = abs(key.hashCode() % filter.iconBacks.size)
                    filter.iconBacks[index]
                } else {
                    null
                }
            val back = backName?.let { maskBitmap(it, sizePx, density) }
            val mask = filter.iconMask?.let { maskBitmap(it, sizePx, density) }
            val upon = filter.iconUpon?.let { maskBitmap(it, sizePx, density) }
            if (back == null && mask == null && upon == null && filter.scale == 1f) {
                return null
            }
            val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            output.density = density
            try {
                val canvas = Canvas(output)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                if (back != null) {
                    canvas.drawBitmap(back, 0f, 0f, paint)
                }
                val scaledIcon = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                try {
                    val iconCanvas = Canvas(scaledIcon)
                    val targetSize = (sizePx * filter.scale).coerceAtLeast(1f)
                    val offset = (sizePx - targetSize) / 2f
                    drawFitCenter(original, iconCanvas, offset, offset, targetSize, targetSize)
                    if (mask != null) {
                        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                        maskPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
                        iconCanvas.drawBitmap(mask, 0f, 0f, maskPaint)
                    }
                    canvas.drawBitmap(scaledIcon, 0f, 0f, paint)
                } finally {
                    scaledIcon.recycle()
                }
                if (upon != null) {
                    canvas.drawBitmap(upon, 0f, 0f, paint)
                }
                val immutable = output.copy(Bitmap.Config.ARGB_8888, false)
                immutable.density = density
                return BitmapDrawable(context.resources, immutable)
            } finally {
                output.recycle()
            }
        }
    }

    fun discover(context: Context): List<Entry> {
        val pm = context.packageManager
        val seen = LinkedHashSet<String>()
        val entries = ArrayList<Entry>()
        for (action in THEME_ACTIONS) {
            val matches =
                try {
                    pm.queryIntentActivities(Intent(action), PackageManager.GET_META_DATA)
                } catch (e: RuntimeException) {
                    Log.w("ButlerHome", "Icon pack query failed for $action", e)
                    emptyList()
                }
            for (info in matches) {
                val pkg = info.activityInfo?.packageName ?: continue
                if (pkg == context.packageName || !seen.add(pkg)) continue
                try {
                    val appInfo = pm.getApplicationInfo(pkg, 0)
                    val label = pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
                    val icon = pm.getApplicationIcon(appInfo)
                    entries.add(Entry(pkg, label, icon))
                } catch (e: RuntimeException) {
                    Log.w("ButlerHome", "Icon pack metadata failed for $pkg", e)
                }
            }
        }
        val collator = Collator.getInstance()
        entries.sortWith { a, b -> collator.compare(a.label, b.label) }
        return entries
    }

    fun load(context: Context, packageName: String): LoadedPack? {
        if (packageName.isEmpty()) return null
        val pm = context.packageManager
        val appInfo =
            try {
                pm.getApplicationInfo(packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                clearCacheIf(packageName)
                return null
            } catch (e: RuntimeException) {
                Log.w("ButlerHome", "Icon pack lookup failed for $packageName", e)
                return null
            }
        val sourceDir = appInfo.publicSourceDir.orEmpty()
        synchronized(cacheLock) {
            val existing = cachedPack
            if (existing != null &&
                existing.packageName == packageName &&
                existing.sourceDir == sourceDir
            ) {
                return existing
            }
        }
        val packResources =
            try {
                pm.getResourcesForApplication(appInfo)
            } catch (e: Exception) {
                Log.w("ButlerHome", "Icon pack resources failed for $packageName", e)
                return null
            }
        val filter = parseAppFilter(packResources, packageName)
        val loaded = LoadedPack(packageName, sourceDir, filter, packResources)
        synchronized(cacheLock) {
            cachedPack = loaded
        }
        return loaded
    }

    fun clearCache() {
        synchronized(cacheLock) {
            cachedPack = null
        }
    }

    private fun clearCacheIf(packageName: String) {
        synchronized(cacheLock) {
            if (cachedPack?.packageName == packageName) {
                cachedPack = null
            }
        }
    }

    private fun parseAppFilter(resources: Resources, packageName: String): IconPackFilter {
        val xmlId = resources.getIdentifier("appfilter", "xml", packageName)
        if (xmlId != 0) {
            try {
                resources.getXml(xmlId).use { parser ->
                    return IconPackFilter.parsePull(parser)
                }
            } catch (e: Exception) {
                Log.w("ButlerHome", "Failed reading res/xml/appfilter.xml from $packageName", e)
            }
        }
        try {
            resources.assets.open("appfilter.xml").use { stream ->
                return IconPackFilter.parseStream(stream)
            }
        } catch (_: Exception) {
            // Fall through to optional res/raw/appfilter.xml.
        }
        val rawId = resources.getIdentifier("appfilter", "raw", packageName)
        if (rawId != 0) {
            try {
                resources.openRawResource(rawId).use { stream ->
                    return IconPackFilter.parseStream(stream)
                }
            } catch (e: Exception) {
                Log.w("ButlerHome", "Failed reading res/raw/appfilter.xml from $packageName", e)
            }
        }
        return IconPackFilter.EMPTY
    }

    private fun rasterizeToSize(drawable: Drawable, sizePx: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        drawFitCenter(drawable, Canvas(bitmap), 0f, 0f, sizePx.toFloat(), sizePx.toFloat())
        return bitmap
    }

    private fun drawFitCenter(
        source: Drawable,
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float
    ) {
        var intrinsicWidth = source.intrinsicWidth
        var intrinsicHeight = source.intrinsicHeight
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            intrinsicWidth = width.toInt().coerceAtLeast(1)
            intrinsicHeight = height.toInt().coerceAtLeast(1)
        }
        source.setBounds(0, 0, intrinsicWidth, intrinsicHeight)
        val matrix = Matrix()
        matrix.setRectToRect(
            RectF(0f, 0f, intrinsicWidth.toFloat(), intrinsicHeight.toFloat()),
            RectF(left, top, left + width, top + height),
            Matrix.ScaleToFit.CENTER
        )
        canvas.save()
        canvas.concat(matrix)
        source.draw(canvas)
        canvas.restore()
    }
}
