package dev.butlerhome.launcher

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.AdapterView.OnItemClickListener
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RemoteViews
import java.text.Collator
import java.util.function.Consumer
import kotlin.math.max
import kotlin.math.min

/** Read-only provider previews. No IDs are allocated and preview controls cannot run. */
internal class WidgetPicker(
    private val activity: HomeActivity,
    providers: List<AppWidgetProviderInfo>,
    private val selected: Consumer<AppWidgetProviderInfo>,
) {
    @JvmField val view: LinearLayout
    @JvmField val list: ListView
    @JvmField val search: EditText
    @JvmField val entries: ArrayList<Entry> = ArrayList()
    private val all = ArrayList<Entry>()

    internal class Entry(
        p: AppWidgetProviderInfo?,
        a: String,
        key: String,
        n: String,
        s: String,
        w: Int,
        h: Int,
    ) {
        @JvmField val provider: AppWidgetProviderInfo? = p
        @JvmField val app: String = a
        @JvmField val appKey: String = key
        @JvmField val name: String = n
        @JvmField val size: String = s
        @JvmField val area: Long = if (w > 0 && h > 0) w.toLong() * h else Long.MAX_VALUE
        @JvmField val width: Int = w
        @JvmField val height: Int = h

        fun header(): Entry {
            return Entry(null, app, appKey, "", "", 0, 0)
        }
    }

    init {
        val density = activity.resources.displayMetrics.density
        for (p in providers) {
            val app = appName(p)
            val name = p.loadLabel(activity.packageManager)
            val w = p.minWidth
            val h = p.minHeight
            val size =
                if (
                    Build.VERSION.SDK_INT >= 31 && p.targetCellWidth > 0 && p.targetCellHeight > 0
                ) {
                    p.targetCellWidth.toString() + " × " + p.targetCellHeight
                } else if (w > 0 && h > 0) {
                    "Minimum " + Math.round(w / density) + " × " + Math.round(h / density) + " dp"
                } else {
                    "Size chosen by app"
                }
            all.add(Entry(p, app, p.provider.packageName, name, size, w, h))
        }
        val collator = Collator.getInstance()
        all.sortWith(
            java.util.Comparator { left: Entry, right: Entry ->
                var order = collator.compare(left.app, right.app)
                if (order == 0) order = left.appKey.compareTo(right.appKey)
                if (order == 0) order = java.lang.Long.compare(left.area, right.area)
                if (order == 0) order = Integer.compare(left.width, right.width)
                if (order == 0) order = Integer.compare(left.height, right.height)
                if (order == 0) order = collator.compare(left.name, right.name)
                order
            }
        )
        view = Style.col(activity)
        view.setPadding(Style.dp(activity, 12f), Style.dp(activity, 8f), Style.dp(activity, 12f), 0)
        search = EditText(activity)
        search.isSingleLine = true
        search.hint = "Search widgets"
        search.textSize = 16f
        search.setTextColor(Style.INK)
        search.setHintTextColor(Style.MUTED)
        search.background = activity.glass.surface(26, GlassControl.DRAWER_OPACITY)
        Style.pad(search, 14)
        view.addView(search, LinearLayout.LayoutParams(-1, Style.dp(activity, 52f)))
        list = ListView(activity)
        list.divider = null
        list.clipToPadding = false
        list.setPadding(0, Style.dp(activity, 8f), 0, Style.dp(activity, 8f))
        view.addView(list, LinearLayout.LayoutParams(-1, Style.dp(activity, 420f)))
        list.adapter =
            object : BaseAdapter() {
                override fun getCount(): Int {
                    return entries.size
                }

                override fun getItem(p: Int): Any {
                    return entries[p]
                }

                override fun getItemId(p: Int): Long {
                    return p.toLong()
                }

                override fun areAllItemsEnabled(): Boolean {
                    return false
                }

                override fun isEnabled(p: Int): Boolean {
                    return entries[p].provider != null
                }

                override fun getView(position: Int, old: View?, parent: ViewGroup): View {
                    return row(entries[position])
                }
            }
        list.onItemClickListener =
            OnItemClickListener { p: AdapterView<*>?, v: View?, n: Int, id: Long ->
                val entry = entries[n]
                if (entry.provider != null) selected.accept(entry.provider)
            }
        search.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, x: Int, c: Int, n: Int) {}

                override fun afterTextChanged(s: Editable) {}

                override fun onTextChanged(s: CharSequence, x: Int, before: Int, count: Int) {
                    filter(s.toString())
                }
            }
        )
        filter("")
    }

    private fun appName(p: AppWidgetProviderInfo): String {
        return try {
            activity.packageManager
                .getApplicationLabel(
                    activity.packageManager.getReceiverInfo(p.provider, 0).applicationInfo
                )
                .toString()
        } catch (e: Exception) {
            p.provider.packageName
        }
    }

    fun filter(query: String) {
        entries.clear()
        var group = ""
        val q = query.trim { it <= ' ' }.lowercase()
        for (entry in all) {
            if (
                (entry.app +
                        " " +
                        entry.name +
                        " " +
                        entry.size +
                        " " +
                        checkNotNull(entry.provider).provider.flattenToString())
                    .lowercase()
                    .contains(q)
            ) {
                if (group != entry.appKey) {
                    entries.add(entry.header())
                    group = entry.appKey
                }
                entries.add(entry)
            }
        }
        (list.adapter as BaseAdapter).notifyDataSetChanged()
        list.setSelection(0)
    }

    private fun row(entry: Entry): View {
        val row = Style.row(activity)
        row.setPadding(
            Style.dp(activity, 4f),
            Style.dp(activity, 10f),
            Style.dp(activity, 4f),
            Style.dp(activity, 10f),
        )
        if (entry.provider == null) {
            val icon = ImageView(activity)
            try {
                icon.setImageDrawable(activity.packageManager.getApplicationIcon(entry.appKey))
            } catch (ignored: Exception) {
                icon.setImageDrawable(activity.packageManager.defaultActivityIcon)
            }
            row.addView(
                icon,
                LinearLayout.LayoutParams(Style.dp(activity, 28f), Style.dp(activity, 28f)),
            )
            val app = Style.text(activity, entry.app, 17, Style.INK)
            app.typeface = Typeface.create("sans-serif-medium", 0)
            app.setPadding(Style.dp(activity, 10f), 0, 0, 0)
            row.addView(app, LinearLayout.LayoutParams(0, -2, 1f))
            row.contentDescription = entry.app + " widgets"
            return row
        }
        val preview = PreviewBox(activity, entry.provider)
        row.addView(
            preview,
            LinearLayout.LayoutParams(Style.dp(activity, 142f), Style.dp(activity, 116f)),
        )
        val labels = Style.col(activity)
        labels.setPadding(Style.dp(activity, 14f), 0, 0, 0)
        val name = Style.text(activity, entry.name, 15, Style.INK)
        name.maxLines = 3
        labels.addView(name)
        Style.gap(labels, 7)
        labels.addView(Style.text(activity, entry.size, 13, Style.MUTED))
        if (preview.mode == "icon") {
            Style.gap(labels, 6)
            labels.addView(Style.text(activity, "Preview not provided", 11, Style.MUTED))
        }
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        row.contentDescription = entry.app + ", " + entry.name + ", " + entry.size
        return row
    }

    internal class PreviewBox(c: HomeActivity, provider: AppWidgetProviderInfo) : FrameLayout(c) {
        @JvmField var mode: String = "icon"
        private var naturalW = 0
        private var naturalH = 0
        private var layout = false

        init {
            background = c.glass.surface(16, GlassControl.DRAWER_OPACITY)
            clipChildren = true
            clipToPadding = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            loadPreview(c, provider)
        }

        private fun loadPreview(c: Context, provider: AppWidgetProviderInfo) {
            if (Build.VERSION.SDK_INT >= 31 && provider.previewLayout != 0) {
                try {
                    val preview =
                        RemoteViews(provider.provider.packageName, provider.previewLayout)
                            .apply(c, this)
                    addView(preview)
                    naturalW = if (provider.minWidth > 0) provider.minWidth else Style.dp(c, 280f)
                    naturalH = if (provider.minHeight > 0) provider.minHeight else Style.dp(c, 160f)
                    naturalW = max(1.0, min(2048.0, naturalW.toDouble())).toInt()
                    naturalH = max(1.0, min(2048.0, naturalH.toDouble())).toInt()
                    layout = true
                    mode = "layout"
                    return
                } catch (ignored: Exception) {
                    removeAllViews()
                }
            }
            var drawable: Drawable? = null
            try {
                drawable = provider.loadPreviewImage(c, c.resources.displayMetrics.densityDpi)
            } catch (ignored: Exception) {}
            if (drawable != null) {
                mode = "image"
            } else {
                try {
                    drawable = provider.loadIcon(c, c.resources.displayMetrics.densityDpi)
                } catch (ignored: Exception) {}
            }
            if (drawable == null) drawable = c.packageManager.defaultActivityIcon
            val image = ImageView(c)
            image.setImageDrawable(drawable)
            image.scaleType = ImageView.ScaleType.FIT_CENTER
            val padding = Style.dp(c, (if (mode == "icon") 32 else 6).toFloat())
            image.setPadding(padding, padding, padding, padding)
            addView(image, LayoutParams(-1, -1))
        }

        override fun onMeasure(w: Int, h: Int) {
            if (!layout) {
                super.onMeasure(w, h)
                return
            }
            setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
            getChildAt(0)
                .measure(
                    MeasureSpec.makeMeasureSpec(naturalW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(naturalH, MeasureSpec.EXACTLY),
                )
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            if (!layout) {
                super.onLayout(ch, l, t, r, b)
                return
            }
            val child = getChildAt(0)
            child.layout(0, 0, naturalW, naturalH)
            val scale =
                min(
                        (width / naturalW.toFloat()).toDouble(),
                        (height / naturalH.toFloat()).toDouble(),
                    )
                    .toFloat()
            child.pivotX = 0f
            child.pivotY = 0f
            child.scaleX = scale
            child.scaleY = scale
            child.translationX = (width - naturalW * scale) / 2
            child.translationY = (height - naturalH * scale) / 2
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            return false
        }
    }
}
