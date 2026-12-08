package dev.butlerhome.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.animation.ValueAnimator.AnimatorUpdateListener
import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.app.WallpaperManager.OnColorsChangedListener
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Drawable.ConstantState
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.PrecomputedText
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.DragEvent
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.View.DragShadowBuilder
import android.view.View.MeasureSpec
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView.OnItemClickListener
import android.widget.AdapterView.OnItemLongClickListener
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.SeekBar.OnSeekBarChangeListener
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import dev.butlerhome.launcher.GridSurface.WidgetScroll
import dev.butlerhome.launcher.HomeStore.DragItem
import dev.butlerhome.launcher.HomeStore.Placement
import java.io.FileDescriptor
import java.io.PrintWriter
import java.text.Collator
import java.util.Arrays
import java.util.Calendar
import java.util.Locale
import java.util.Stack
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal class HomeActivity : Activity() {
    lateinit var glass: Glass
    private var glassDock: GlassDock? = null
    private var returnDiagnostics: HomeReturnDiagnostics? = null
    private var drawerGlass: LiquidGlass? = null
    private var searchGlass: LiquidGlass? = null
    lateinit var rotation: WallpaperRotation
    private var wallpaperFrame: String? = ""
    private val rotationTick = Runnable { this.requestRotation() }
    private val settleWallpaper = Runnable { this.openWallpaperGate() }
    private var drewSinceResume = false
    private var touching = false
    private var rotationRequested = false
    private var refreshInFlight = false

    @Volatile private var wallpaperReady = false
    private var catalogDirty = true
    private var jobScheduleChecked = false
    lateinit var store: HomeStore
    lateinit var pages: Pages
    lateinit var widgets: WidgetPanel
    private var widgetPageEntry: WidgetPageEntry? = null
    lateinit var homeGrid: GridSurface
    lateinit var widgetGrid: GridSurface

    @JvmField var editing: Boolean = false
    private var weatherLocation: WidgetWeatherLocation? = null
    private var resumed = false
    private lateinit var root: FrameLayout
    private lateinit var dockLayer: FrameLayout
    private lateinit var dock: LinearLayout
    private lateinit var editBar: LinearLayout
    private lateinit var dockScroll: HorizontalScrollView
    private var folderOverlay: FolderOverlay? = null
    private var dockPreview: List<String>? = null
    private var pendingDockOrder: List<String>? = null
    private val previewDockOrder = Runnable {
        dockPreview = pendingDockOrder
        pendingDockOrder = null
        renderDock()
    }
    private var dockScrollStep = 0
    private val scrollDraggedDock = object : Runnable {
        override fun run() {
            if (dockScrollStep == 0 || !dockScroll.canScrollHorizontally(dockScrollStep)) return
            dockScroll.scrollBy(dockScrollStep, 0)
            dockScroll.postOnAnimation(this)
        }
    }
    private var dockSizePercent = 0
    private var dockSpacingPercent = GlassDock.DEFAULT_SPACING_PERCENT
    private var dockHeight = 0
    private var dockIconSize = 0
    private var preferredDockSlotWidth = 0
    private var dockSlotWidth = 0
    private var appearanceDialog: AlertDialog? = null
    private var dockSpacingDialog: AlertDialog? = null
    private var settingsDialog: AlertDialog? = null
    private var settingsSwipeDownSwitch: android.widget.Switch? = null
    private var updatingSwipeDownSwitch = false
    private var settingsNotificationBadgesSwitch: android.widget.Switch? = null
    private var updatingNotificationBadgesSwitch = false
    private var swipeDownNotifications = false
    private var notificationBadges = true
    private var swipeUpApp = ""
    private var iconPack = ""
    private var shadeServiceEnabled = false
    private var pendingSwipeDownEnable = false
    private var notificationListenerEnabled = false
    private var pendingNotificationBadgesEnable = false
    private var wallpaper: WallpaperManager? = null
    private var wallpaperGeneration = 0
    private val systemBarShade = SystemBarShade()
    private val wallpaperColors = OnColorsChangedListener { colors: WallpaperColors?, which: Int ->
        if (wallpaperFrame!!.isEmpty() && (which and WallpaperManager.FLAG_SYSTEM) != 0) {
            wallpaperGeneration++
            updateSystemBars(colors)
        }
    }
    private lateinit var search: EditText
    private lateinit var list: ListView
    private var letterBubble: TextView? = null
    private lateinit var rail: AlphabetRail
    private var letterTouchY = 0f
    private var letterListDownY = 0f
    private var drawerStateToRestore: Bundle? = null
    private var rowHeights = IntArray(0)
    private var letterRowsWidth = 0
    private var letterJumpGeneration = 0
    private var letterMeasureGeneration = 0
    private var letterSpacing = false
    private var measureRow: DrawerRow? = null
    private val sectionStart = IntArray(AlphabetRail.LETTERS.length + 1)
    private val dragRows = FloatArray(AlphabetRail.LETTERS.length + 2)
    private var pendingPosition = 0
    private var pendingOffset = 0
    private var pendingGeneration = 0
    private var paddingLayoutPending = false
    private var refineGeneration = -1
    private var refineRow = 0
    private var refineProgress = 0f
    private val applyLetterSelection =
        object : OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                list.viewTreeObserver.removeOnGlobalLayoutListener(this)
                paddingLayoutPending = false
                if (pendingGeneration == letterJumpGeneration) {
                    list.setSelectionFromTop(pendingPosition, pendingOffset)
                }
            }
        }
    private var drawerTextParams: PrecomputedText.Params? = null
    private var highRefresh: HomeRefresh? = null
    private val main = Handler(Looper.getMainLooper())
    private val hideLetter = Runnable {
        if (letterBubble != null) letterBubble!!.visibility = View.INVISIBLE
    }
    private val apps = ArrayList<LauncherActivityInfo>()
    private val filtered = ArrayList<LauncherActivityInfo>()
    private val icons = HashMap<String?, ConstantState?>()
    private var placeholderIcon: ConstantState? = null
    private val appText = HashMap<String?, AppText>()
    private val componentIds = ConcurrentHashMap<ComponentName, String>()
    private val rasterDp = ConcurrentHashMap<String?, Int>()
    private val dockRasterQueued = HashMap<String, Int>()
    private var artworkEpoch: Long = 0
    private val appImages = WeakHashMap<ImageView, String>()
    private val badgeViews = WeakHashMap<NotificationBadgeView, BadgeBinding>()
    private val notificationsChanged: () -> Unit = { refreshNotificationBadges() }

    private class BadgeBinding(val key: String, val target: View, val baseDescription: String)

    private class AppText(val label: String) {
        val search: String = label.lowercase(Locale.getDefault())
        val initial: String
        var rendered: PrecomputedText? = null

        init {
            val trimmed = label.trim { it <= ' ' }
            val first =
                if (trimmed.isEmpty()) {
                    "#"
                } else {
                    trimmed.substring(0, 1).uppercase(Locale.getDefault())
                }
            initial = if (first.length == 1 && first[0] >= 'A' && first[0] <= 'Z') first else "#"
        }
    }

    private val loader: ExecutorService = Executors.newSingleThreadExecutor()
    private var launcher: LauncherApps? = null
    private var adapter: BaseAdapter? = null
    private var started = false

    @Volatile private var generation = 0
    private var catalogSignature: String? = ""
    private val rotationChanged =
        OnSharedPreferenceChangeListener { prefs: SharedPreferences?, key: String? ->
            if ("file" == key && started) {
                requestRotation()
            }
        }

    private val catalogChanged = Runnable {
        catalogSignature = ""
        reload()
    }

    public override fun onCreate(state: Bundle?) {
        val diagnosticBegan = SystemClock.elapsedRealtimeNanos()
        val diagnosticWall = System.currentTimeMillis()
        super.onCreate(state)
        returnDiagnostics = HomeReturnDiagnostics(this, diagnosticBegan, diagnosticWall)
        glass = Glass(this)
        store = HomeStore(this)
        launcher = applicationContext.getSystemService(LauncherApps::class.java)
        widgets = WidgetPanel(this, store)
        widgetPageEntry = WidgetPageEntry(widgets.manager, loader)
        weatherLocation = WidgetWeatherLocation(this, widgets.manager)
        installRoot()
        createPages()
        createEditBar()
        createDock()
        restoreHome(state)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                this.back()
            }
        }
        returnDiagnostics!!.leave("create", diagnosticBegan)
    }

    private fun installRoot() {
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.setDecorFitsSystemWindows(false)
        root = FrameLayout(this)
        root.isFocusableInTouchMode = true
        root.requestFocus()
        setContentView(root)
        root.setOnApplyWindowInsetsListener { view: View, insets: WindowInsets ->
            val content =
                insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            view.setPadding(content.left, content.top, content.right, content.bottom)
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            if (::pages.isInitialized) {
                pages.keyboardInset((content.bottom - bars.bottom).coerceAtLeast(0))
            }
            systemBarShade.top = bars.top
            systemBarShade.bottom = bars.bottom
            systemBarShade.invalidateSelf()
            insets
        }
        wallpaper = getSystemService(WallpaperManager::class.java)
        rotation = WallpaperRotation(this)
        root.foreground = systemBarShade
        root.viewTreeObserver.addOnDrawListener {
            if (resumed && !drewSinceResume) {
                drewSinceResume = true
                armWallpaperGate()
            }
        }
        HomeArtworkCache.initialize(applicationContext)
        HomeArtworkCache.subscribe(catalogChanged)
    }

    private fun createPages() {
        pages = Pages(this)
        root.addView(pages, FrameLayout.LayoutParams(-1, -1))
        widgetGrid = GridSurface(this, 0)
        homeGrid = GridSurface(this, 1)
        pages.addView(WidgetScroll(this, widgetGrid))
        pages.addView(homeGrid)
        pages.addView(appPage())
        dockLayer = FrameLayout(this)
        pages.addView(dockLayer)
        pages.changed = Runnable {
            syncWidgetVisibility()
            syncEditBar()
            if (pages.page != 2) {
                hideKeyboard()
                clearLetterSpacing()
            }
            positionDock()
        }
        pages.scrolled = Runnable {
            highRefresh?.motion(350)
            positionDock()
            if (pages.drawerProgress() > 0) invalidateDrawerGlass()
        }
    }

    private lateinit var dragActions: LinearLayout
    private var drawerBeforeDrag: Bundle? = null
    private var drawerDrag: DragItem? = null

    fun showEditMenu(anchor: View, actions: Map<String, () -> Unit>) {
        val rows = Style.col(this)
        val panel = android.widget.ScrollView(this)
        panel.addView(rows)
        glass.stylePanel(panel, 22)
        val popup = android.widget.PopupWindow(panel, Style.dp(this, 224f), -2, true)
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        popup.isOutsideTouchable = true
        popup.elevation = Style.dp(this, 8f).toFloat()
        for ((label, action) in actions) {
            val row = Style.button(this, label, label) {
                popup.dismiss()
                action()
            }
            row.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            row.textSize = 17f
            row.setPadding(Style.dp(this, 18f), 0, Style.dp(this, 12f), 0)
            if (label.startsWith("Remove")) row.setTextColor(0xffff453a.toInt())
            val icon = when (label) {
                "Edit Stack" -> R.drawable.ic_menu_stack
                "Edit Home Screen" -> R.drawable.ic_menu_grid
                "Add Widget" -> R.drawable.ic_menu_add
                "Launcher Settings" -> android.R.drawable.ic_menu_preferences
                "Resize" -> R.drawable.ic_widget_resize
                "Edit Widget", "Rename" -> android.R.drawable.ic_menu_edit
                else -> if (label.startsWith("Remove")) R.drawable.ic_uninstall else 0
            }
            if (icon != 0) {
                val drawable = getDrawable(icon)?.mutate()
                val size = Style.dp(this, 20f)
                drawable?.setBounds(0, 0, size, size)
                row.setCompoundDrawablesRelative(null, null, drawable, null)
                row.compoundDrawableTintList = ColorStateList.valueOf(row.currentTextColor)
            }
            rows.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        popup.showAsDropDown(anchor, 0, Style.dp(this, 4f))
    }

    private fun createEditBar() {
        editBar = Style.row(this)
        val edit = Style.button(this, "Edit", "Edit", glass.surface(24)) {
            showEditMenu(
                editBar.getChildAt(0),
                linkedMapOf(
                    "Add Widget" to ::newWidget,
                    "Launcher Settings" to ::settings
                )
            )
        }
        val done = Style.button(this, "Done", "Done editing", glass.surface(24)) {
            setEditing(false)
        }
        for (button in listOf(edit, done)) {
            button.textSize = 16f
            button.setPadding(Style.dp(this, 18f), 0, Style.dp(this, 18f), 0)
            if (button === done) editBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            editBar.addView(button, LinearLayout.LayoutParams(-2, Style.dp(this, 44f)))
        }
        val bar = FrameLayout.LayoutParams(-1, Style.dp(this, 56f), Gravity.TOP)
        bar.setMargins(Style.dp(this, 12f), Style.dp(this, 4f), Style.dp(this, 12f), 0)
        root.addView(editBar, bar)

        dragActions = Style.row(this).apply { visibility = View.GONE }
        val cancel = drawerDropTarget("Cancel", 0xff385777.toInt()) { cancelDrawerDrag() }
        val uninstall = drawerDropTarget("Uninstall", 0xffa73441.toInt(), ::requestUninstall)
        uninstall.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_uninstall, 0, 0, 0)
        uninstall.compoundDrawableTintList = ColorStateList.valueOf(uninstall.currentTextColor)
        uninstall.compoundDrawablePadding = Style.dp(this, 8f)
        dragActions.addView(cancel, LinearLayout.LayoutParams(-2, -1))
        val beside = LinearLayout.LayoutParams(-2, -1)
        beside.marginStart = Style.dp(this, 8f)
        dragActions.addView(uninstall, beside)
        val targetAt = FrameLayout.LayoutParams(
            -2,
            Style.dp(this, 48f),
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        )
        targetAt.topMargin = Style.dp(this, 8f)
        root.addView(dragActions, targetAt)
    }

    private fun drawerDropTarget(label: String, hover: Int, drop: (DragItem) -> Unit): TextView =
        Style.title(this, label, 16).apply {
            gravity = Gravity.CENTER
            val padding = Style.dp(context, 16f)
            setPadding(padding, 0, padding, 0)
            background = glass.surface(28)
            foreground = android.graphics.drawable.StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_activated),
                    android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = Style.dp(context, 28f).toFloat()
                        setStroke(Style.dp(context, 3f), hover)
                    }
                )
            }
            setOnDragListener { _, event ->
                val item = drawerDrag
                if (item == null || event.localState !== item) return@setOnDragListener false
                when (event.action) {
                    DragEvent.ACTION_DRAG_ENTERED -> isActivated = true

                    DragEvent.ACTION_DRAG_EXITED -> isActivated = false

                    DragEvent.ACTION_DROP -> drop(item)

                    DragEvent.ACTION_DRAG_ENDED -> {
                        finishDrawerDrag()
                        setEditing(true)
                    }
                }
                true
            }
        }

    private fun createDock() {
        val scroll =
            object : HorizontalScrollView(this) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean = glassDock != null &&
                    glassDock!!.interactive() &&
                    super.dispatchTouchEvent(event)
            }
        dockLayer.setOnDragListener { _, event -> handleDockDrag(event, event.x - dockScroll.left) }
        dockScroll = scroll
        scroll.setHorizontalScrollBarEnabled(false)
        scroll.setFillViewport(true)
        scroll.setPadding(0, 0, 0, 0)
        dock = Style.row(this)
        dock.clipChildren = false
        dock.clipToPadding = false
        dock.gravity = Gravity.CENTER_VERTICAL
        dockSizePercent = store.prefs.getInt(DOCK_SIZE_PREF, GlassDock.DEFAULT_SIZE_PERCENT)
        if (dockSizePercent !in DOCK_SIZES) {
            dockSizePercent = GlassDock.DEFAULT_SIZE_PERCENT
        }
        dockSpacingPercent = store.prefs.getInt(
            DOCK_SPACING_PREF,
            GlassDock.DEFAULT_SPACING_PERCENT
        ).coerceIn(0, 100)
        swipeDownNotifications = store.prefs.getBoolean(SWIPE_DOWN_NOTIFICATIONS_PREF, false)
        notificationBadges = store.prefs.getBoolean(NOTIFICATION_BADGES_PREF, true)
        swipeUpApp = store.prefs.getString(SWIPE_UP_APP_PREF, "").orEmpty()
        iconPack = store.prefs.getString(ICON_PACK_PREF, "").orEmpty()
        shadeServiceEnabled = NotificationShadeService.isEnabled(this)
        notificationListenerEnabled = NotificationBadgeService.isEnabled(this)
        scroll.addView(dock, FrameLayout.LayoutParams(-2, -1))
        glassDock = GlassDock(this, scroll, dockLayer)
        highRefresh = HomeRefresh(this, root, pages, list, scroll, rail, search)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { oldFocus: View?, newFocus: View? ->
            if (newFocus != null && newFocus !== search && newFocus.onCheckIsTextEditor()) {
                pages.widgetKeyboard()
            }
        }
        // Includes nested native widget/ListView flings after the finger lifts.
        root.viewTreeObserver.addOnScrollChangedListener { highRefresh!!.motion(350) }
        pages.addOnLayoutChangeListener {
                v: View?,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ->
            if (right - left != oldRight - oldLeft) positionDock()
        }
    }

    private fun restoreHome(state: Bundle?) {
        val retained = lastNonConfigurationInstance as RetainedHome?
        if (
            retained != null &&
            retained.artworkEpoch == HomeArtworkCache.epoch() &&
            retained.configuration == resources.configuration
        ) {
            apps.addAll(retained.apps)
            appText.putAll(retained.text)
            icons.putAll(retained.icons)
            catalogSignature = retained.signature
        }
        artworkEpoch = HomeArtworkCache.epoch()
        if (icons.isEmpty()) {
            val ready = HomeArtworkCache.get(resources)
            if (ready != null) {
                icons.putAll(ready.icons)
                catalogSignature = ready.signature
                for ((key, value) in ready.labels) {
                    appText[key] = AppText(value)
                }
            }
        }
        returnDiagnostics!!.attach(root, dockScroll, dock) { store.dock.size }
        renderLayout()
        if (state != null) {
            pages.page = max(0.0, min(2.0, state.getInt("page", 1).toDouble())).toInt()
            val drawerState = state.getBundle("drawer")
            if (pages.page == 2 && drawerState != null) {
                search.setText(drawerState.getString("query", ""))
                drawerStateToRestore = drawerState
            }
        }
        if (retained != null) {
            if (!apps.isEmpty()) {
                filter()
                restoreDrawerViewport()
            }
            if (retained.wallpaper != null) {
                showWallpaper(retained.wallpaper, retained.previous, retained.playTime)
                wallpaperFade?.pause()
            }
        }
    }

    fun setEditing(on: Boolean) {
        if (editing == on) return
        if (!on) widgets.closeMemberEditor()
        editing = on
        hideKeyboard()
        renderLayout()
    }

    fun syncEditBar() {
        if (!::editBar.isInitialized) return
        editBar.visibility = if (editing && drawerDrag == null) View.VISIBLE else View.GONE
        val pageAt = pages.layoutParams as FrameLayout.LayoutParams
        val top = if (editing || drawerDrag != null) Style.dp(this, 66f) else 0
        if (pageAt.topMargin != top || pageAt.bottomMargin != 0) {
            pageAt.topMargin = top
            pageAt.bottomMargin = 0
            pages.layoutParams = pageAt
        }
    }

    fun renderLayout() {
        if (!::homeGrid.isInitialized) return
        syncWidgetVisibility()
        for (stack in store.stacks) {
            WidgetSizing.fitSelected(this, stack)
        }
        syncEditBar()
        renderDock()
        homeGrid.render()
        widgetGrid.render()
    }

    fun syncSelectedWidget(stack: HomeStore.Stack) {
        if (Build.VERSION.SDK_INT >= 31 && !stack.ids.isEmpty()) {
            val info = widgets.manager.getAppWidgetInfo(stack.ids[stack.selected])
            stack.maxHostHeightPx = info?.maxResizeHeight ?: 0
            widgetGrid.requestLayout()
        }
        syncWidgetVisibility()
    }

    private var energyVisible = false
    private val visibleEnergyTick: Runnable =
        object : Runnable {
            override fun run() {
                if (!energyVisible) return
                sendBroadcast(
                    Intent(CompanionConfig.PACKAGE + ".REFRESH_VISIBLE_ENERGY")
                        .setComponent(
                            ComponentName(
                                CompanionConfig.PACKAGE,
                                CompanionConfig.PACKAGE + ".LauncherActionReceiver"
                            )
                        )
                        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                )
                main.postDelayed(this, 60000)
            }
        }

    fun syncWidgetVisibility() {
        if (!CompanionConfig.ENABLED) return
        val showing = started && pages.page == 0
        val focused = hasWindowFocus()
        widgetPageEntry!!.sync(showing, focused, store.stacks)
        weatherLocation!!.sync(showing && resumed, focused, store.stacks)
        // Only the selected Energy widget keeps its existing while-visible cadence.
        var visible = false
        if (showing && focused) {
            for (stack in store.stacks) {
                if (stack.page != 0 || stack.ids.isEmpty()) continue
                val info =
                    widgets.manager.getAppWidgetInfo(
                        stack.ids[Math.floorMod(stack.selected, stack.ids.size)]
                    )
                if (
                    info != null &&
                    (
                        (CompanionConfig.PACKAGE + ".EnergyWidget") == info.provider.className ||
                            (CompanionConfig.PACKAGE + ".EnergyWideWidget") ==
                            info.provider.className
                        )
                ) {
                    visible = true
                    break
                }
            }
        }
        if (energyVisible == visible) return
        energyVisible = visible
        main.removeCallbacks(visibleEnergyTick)
        if (visible) main.postDelayed(visibleEnergyTick, 60000)
    }

    private fun newWidget() {
        val page = if (pages.page == 0) 0 else 1
        widgets.pick(page = page)
    }

    private fun invalidateDrawerGlass() {
        drawerGlass!!.invalidateSelf()
        searchGlass!!.invalidateSelf()
    }

    private fun appPage(): View {
        val frame = FrameLayout(this)
        frame.setOnClickListener { v: View? -> pages.show(1, true) }
        val body = FrameLayout(this)
        drawerGlass = glass.surface(32)
        body.background = drawerGlass
        body.clipToOutline = true
        body.isClickable = true
        val panelAt = FrameLayout.LayoutParams(-1, -1)
        panelAt.rightMargin = Style.dp(this, 14f)
        panelAt.bottomMargin = Style.dp(this, 60f)
        frame.addView(body, panelAt)
        val searchPill = createDrawerSearch()
        addDrawerRows(body)
        addAlphabetRail(frame, panelAt.bottomMargin)
        val searchAt = FrameLayout.LayoutParams(-1, Style.dp(this, 52f), Gravity.BOTTOM)
        searchAt.rightMargin = panelAt.rightMargin
        frame.addView(searchPill, searchAt)
        list.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) measureLetterRows()
        }
        list.viewTreeObserver.addOnGlobalLayoutListener(::refineScrubPosition)
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> invalidateDrawerGlass() }
        addLetterBadge(frame)
        search.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, a: Int, c: Int, n: Int) = Unit

                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {
                    drawerStateToRestore = null
                    filter()
                }

                override fun afterTextChanged(e: Editable) = Unit
            }
        )
        body.isFocusableInTouchMode = true
        return frame
    }

    private fun createDrawerSearch(): FrameLayout {
        // Keep the wallpaper lens anchored when a long query scrolls inside the field.
        val searchPill = FrameLayout(this)
        searchGlass = glass.surface(26)
        searchPill.background = searchGlass
        search = EditText(this)
        search.isSingleLine = true
        search.textSize = 17f
        search.setTextColor(Style.ink(this, Style.INK))
        search.setHintTextColor(Style.ink(this, Style.MUTED))
        search.hint = "Search apps"
        search.background = null
        Style.legible(search)
        Style.pad(search, 14)
        searchPill.addView(search, FrameLayout.LayoutParams(-1, -1))
        return searchPill
    }

    private fun addDrawerRows(body: FrameLayout) {
        list = ListView(this)
        list.divider = null
        list.isVerticalScrollBarEnabled = false
        // The first row starts inset, but scrolling rows draw up to the glass outline.
        list.setPadding(0, Style.dp(this, 12f), 0, Style.dp(this, 8f))
        list.clipToPadding = false
        val rowsAt = FrameLayout.LayoutParams(-1, -1)
        rowsAt.setMargins(Style.dp(this, 8f), 0, Style.dp(this, 50f), 0)
        body.addView(list, rowsAt)
        adapter =
            object : BaseAdapter() {
                override fun getCount(): Int = filtered.size

                override fun getItem(p: Int): Any = filtered[p]

                override fun getItemId(p: Int): Long = p.toLong()

                override fun getView(p: Int, old: View?, parent: ViewGroup): View =
                    drawerRow(p, true, old)
            }
        list.adapter = adapter
        list.onItemClickListener = OnItemClickListener { _, _, pos, _ -> launch(filtered[pos]) }
        measureRow = DrawerRow()
        drawerTextParams = measureRow!!.metrics
        list.onItemLongClickListener = OnItemLongClickListener { _, v, pos, _ ->
            val item = DragItem(id(filtered[pos]), null)
            drawerDrag = item
            drawerBeforeDrag = saveDrawerState()
            dragActions.visibility = View.VISIBLE
            beginAppDrag(v, item)
        }
    }

    private fun addAlphabetRail(frame: FrameLayout, panelBottom: Int) {
        rail =
            AlphabetRail(
                this,
                { slot: Int, coordinate: Float, localY: Float, tap: Boolean ->
                    this.scrubLetter(slot, coordinate, localY, tap)
                },
                { main.postDelayed(hideLetter, 350) }
            )
        rail.cancel = Runnable {
            ++letterJumpGeneration
            hideLetter.run()
        }
        list.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                letterListDownY = event.y
            } else if (
                event.actionMasked == MotionEvent.ACTION_MOVE &&
                abs(event.y - letterListDownY) > ViewConfiguration.get(this).scaledTouchSlop
            ) {
                clearLetterSpacing()
            }
            false
        }
        // The glyphs stay inset while the hit area reaches the physical right edge.
        val railAt = FrameLayout.LayoutParams(Style.dp(this, 64f), -1, Gravity.RIGHT)
        railAt.topMargin = Style.dp(this, 12f)
        railAt.bottomMargin = panelBottom + Style.dp(this, 12f)
        frame.addView(rail, railAt)
    }

    private fun addLetterBadge(frame: FrameLayout) {
        val badge = Style.dp(this, 48f)
        val bubble = Style.text(this, "", 26, Style.INK)
        letterBubble = bubble
        bubble.gravity = Gravity.CENTER
        bubble.background = Style.badge(this)
        bubble.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        bubble.visibility = View.INVISIBLE
        root.addView(
            letterBubble,
            FrameLayout.LayoutParams(badge, badge, Gravity.TOP or Gravity.LEFT)
        )
        val paneLocation = IntArray(2)
        val rootLocation = IntArray(2)
        root.viewTreeObserver.addOnPreDrawListener {
            if (bubble.visibility != View.VISIBLE) return@addOnPreDrawListener true
            if (pages.drawerProgress() < .99f) {
                hideLetter.run()
                return@addOnPreDrawListener true
            }
            frame.getLocationInWindow(paneLocation)
            root.getLocationInWindow(rootLocation)
            val y = rail.top + letterTouchY - badge * .5f
            bubble.x =
                max(
                    0.0,
                    (paneLocation[0] - rootLocation[0] - Style.dp(this, 8f) - badge).toDouble()
                )
                    .toFloat()
            bubble.y =
                (
                    paneLocation[1] - rootLocation[1] +
                        max(
                            rail.top.toDouble(),
                            min((rail.bottom - badge).toDouble(), y.toDouble())
                        )
                    )
                    .toFloat()
            true
        }
    }

    private inner class DrawerRow : LinearLayout(this@HomeActivity) {
        val letter: TextView
        val label: TextView
        val image: ImageView
        val metrics: PrecomputedText.Params
        var iconKey: String? = null
        var iconSource: ConstantState? = null
        var rowPosition: Int = -1
        var rowGeneration: Int = 0

        override fun onMeasure(width: Int, height: Int) {
            super.onMeasure(width, height)
            if (
                rowGeneration == letterMeasureGeneration &&
                rowPosition >= 0 &&
                rowPosition < rowHeights.size &&
                measuredWidth == letterRowsWidth
            ) {
                rowHeights[rowPosition] = measuredHeight
            }
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Style.dp(this@HomeActivity, 5f), 0, Style.dp(this@HomeActivity, 5f))
            letter = Style.text(this@HomeActivity, "", 12, Style.MUTED)
            addView(letter, LayoutParams(Style.dp(this@HomeActivity, 14f), -2))
            image = ImageView(this@HomeActivity)
            addView(
                image,
                LayoutParams(Style.dp(this@HomeActivity, 30f), Style.dp(this@HomeActivity, 30f))
            )
            label = Style.text(this@HomeActivity, "", 15, Style.INK)
            label.maxLines = 2
            label.ellipsize = TextUtils.TruncateAt.END
            label.setPadding(Style.dp(this@HomeActivity, 8f), 0, Style.dp(this@HomeActivity, 8f), 0)
            addView(label, LayoutParams(0, -2, 1f))
            metrics = label.textMetricsParams
        }
    }

    private fun drawerRow(p: Int, withIcon: Boolean, recycled: View?): View {
        val app = filtered[p]
        val row = if (recycled is DrawerRow) recycled else DrawerRow()
        if (row.label.currentTextColor != Style.ink(this, Style.INK)) Style.refreshInk(row)
        val group = if (p == 0 || initial(filtered[p - 1]) != initial(app)) initial(app) else ""
        if (!TextUtils.equals(row.letter.text, group)) row.letter.text = group
        val details = text(app)
        val name = details.label
        if (!TextUtils.equals(row.label.text, name)) {
            row.label.text =
                if (details.rendered == null || row.metrics != details.rendered!!.params) {
                    name
                } else {
                    details.rendered
                }
        }
        val key = if (withIcon) id(app) else null
        val source = if (withIcon) icons[key] else null
        if (row.iconKey != key || row.iconSource !== source) {
            row.image.setImageDrawable(if (withIcon) icon(app) else null)
            row.iconKey = key
            row.iconSource = source
        }
        row.contentDescription = name
        row.rowPosition = p
        row.rowGeneration = letterMeasureGeneration
        return row
    }

    private fun clearLetterSpacing() {
        if (!::list.isInitialized || !letterSpacing) return
        val first = list.firstVisiblePosition
        val top = if (list.childCount == 0) Style.dp(this, 12f) else list.getChildAt(0).top
        letterSpacing = false
        alignLetterRow(first, top, Style.dp(this, 12f), Style.dp(this, 8f))
    }

    private fun alignLetterRow(position: Int, top: Int, padTop: Int, padBottom: Int) {
        pendingGeneration = ++letterJumpGeneration
        pendingPosition = position
        pendingOffset = top - padTop
        if (list.paddingTop == padTop && list.paddingBottom == padBottom) {
            if (!paddingLayoutPending) list.setSelectionFromTop(position, pendingOffset)
            return
        }
        // ListView refreshes its internal list-padding cache during measurement.
        // Select after that layout so the previous padding cannot shift the row.
        if (!paddingLayoutPending) {
            paddingLayoutPending = true
            list.viewTreeObserver.addOnGlobalLayoutListener(applyLetterSelection)
        }
        list.setPadding(0, padTop, 0, padBottom)
        list.requestLayout()
    }

    private fun invalidateLetterRows() {
        ++letterMeasureGeneration
        rowHeights = IntArray(filtered.size)
    }

    private fun measureLetterRows() {
        val width = list.width
        if (width <= 0) return
        if (letterRowsWidth != width || rowHeights.size != filtered.size) {
            letterRowsWidth = width
            invalidateLetterRows()
        }
    }

    private fun rowHeight(position: Int): Int {
        if (rowHeights[position] > 0) return rowHeights[position]
        if (measureRow == null) measureRow = DrawerRow()
        val row = drawerRow(position, false, measureRow!!)
        row.measure(
            MeasureSpec.makeMeasureSpec(letterRowsWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        )
        return row.measuredHeight.also { rowHeights[position] = it }
    }

    private fun scrubLetter(slot: Int, coordinate: Float, localY: Float, tap: Boolean): Int {
        main.removeCallbacks(hideLetter)
        if (search.hasFocus()) hideKeyboard()
        val last = filtered.size - 1
        var active = slot
        if (last >= 0 && list.width > 0 && list.height > 0) {
            if (tap) {
                val row = min(last.toDouble(), sectionStart[slot].toDouble()).toInt()
                val height = rowHeight(row)
                val finger = rail.top + localY
                positionRailRow(row, Math.round(alignedTop(height, finger)), height, true)
            } else {
                // Index 0 and the final index are rail edges; the other knots are glyph centers.
                var knot = if (coordinate < 0) 2 * coordinate + 1 else coordinate + 1
                val lastSlot: Int = AlphabetRail.LETTERS.length - 1
                if (coordinate > lastSlot) knot = lastSlot + 1 + 2 * (coordinate - lastSlot)
                knot = max(0.0, min((dragRows.size - 1).toDouble(), knot.toDouble())).toFloat()
                val lower = min(knot.toInt().toDouble(), (dragRows.size - 2).toDouble()).toInt()
                val target =
                    dragRows[lower] + (knot - lower) * (dragRows[lower + 1] - dragRows[lower])
                val row = target.toInt()
                val progress = target - row
                val height = cachedHeight(row, minimumRowHeight())
                positionRailRow(
                    row,
                    -min((height - 1).toDouble(), Math.round(progress * height).toDouble()).toInt(),
                    height,
                    false
                )
                if (rowHeights[row] == 0) {
                    refineGeneration = letterJumpGeneration
                    refineRow = row
                    refineProgress = progress
                }
                active = 0
                while (active < lastSlot && sectionStart[active + 1] <= row) {
                    active++
                }
            }
        }
        letterTouchY = localY
        val label: String = AlphabetRail.LABELS.get(active)
        if (!TextUtils.equals(letterBubble!!.text, label)) letterBubble!!.text = label
        letterBubble!!.visibility = View.VISIBLE
        return active
    }

    private fun minimumRowHeight(): Int = Style.dp(this, 30f) + 2 * Style.dp(this, 5f)

    private fun positionRailRow(row: Int, y: Int, height: Int, tap: Boolean) {
        val minimum = minimumRowHeight()
        val padTop =
            if (tap) {
                max(Style.dp(this, 12f).toDouble(), (y - row * minimum).toDouble()).toInt()
            } else {
                0
            }
        // Keep the scrollable end inset fixed throughout a drag. Changing padding
        // on every move makes ListView defer each new selection for another layout.
        val padBottom =
            if (tap) {
                max(
                    Style.dp(this, 8f).toDouble(),
                    (list.height - y - height - (filtered.size - 1 - row) * minimum).toDouble()
                )
                    .toInt()
            } else {
                max(0.0, (list.height - minimum).toDouble()).toInt()
            }
        letterSpacing = true
        alignLetterRow(row, y, padTop, padBottom)
    }

    private fun refineScrubPosition() {
        if (refineGeneration != letterJumpGeneration || paddingLayoutPending) return
        val current = list.getChildAt(refineRow - list.firstVisiblePosition) ?: return
        refineGeneration = -1
        rowHeights[refineRow] = current.height
        val height = rowHeights[refineRow]
        val top =
            -min((height - 1).toDouble(), Math.round(refineProgress * height).toDouble()).toInt()
        if (current.top != top) positionRailRow(refineRow, top, height, false)
    }

    private fun cachedHeight(row: Int, minimum: Int): Int =
        if (rowHeights[row] > 0) rowHeights[row] else minimum

    private fun alignedTop(height: Int, finger: Float): Float =
        max(0.0, min((list.height - height).toDouble(), (finger - height * .5f).toDouble()))
            .toFloat()

    private fun text(a: LauncherActivityInfo): AppText {
        val key = id(a)
        var value = appText[key]
        if (value == null) {
            value = AppText(a.label.toString())
            appText[key] = value
        }
        return value
    }

    fun label(a: LauncherActivityInfo): String = text(a).label

    private fun initial(a: LauncherActivityInfo): String = text(a).initial

    private fun hiddenApps(): Set<String?> =
        HomeSettings.preferences(this, "drawer").getStringSet("hidden", emptySet()).orEmpty()

    private fun hiddenAppsDialog() {
        val chosen: MutableSet<String?> = HashSet(hiddenApps())
        Glass.Builder(this)
            .setTitle("Hidden apps")
            .setView(hiddenChoices(chosen))
            .setPositiveButton("Save") { dialog: DialogInterface?, which: Int ->
                saveHidden(chosen)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun saveHidden(chosen: Set<String?>) {
        HomeSettings.preferences(this, "drawer")
            .edit()
            .putStringSet("hidden", HashSet(chosen))
            .apply()
        filter()
    }

    private fun hiddenChoices(chosen: MutableSet<String?>): ListView {
        val entries = ArrayList(apps)
        val choices = ListView(this)
        choices.adapter =
            object : BaseAdapter() {
                override fun getCount(): Int = entries.size

                override fun getItem(i: Int): Any = entries[i]

                override fun getItemId(i: Int): Long = i.toLong()

                override fun getView(i: Int, recycled: View?, parent: ViewGroup): View {
                    val app = entries[i]
                    val row = Style.row(this@HomeActivity)
                    Style.pad(row!!, 8)
                    val image = ImageView(this@HomeActivity)
                    image.setImageDrawable(icon(app))
                    appImages[image] = id(app)
                    row.addView(
                        image,
                        LinearLayout.LayoutParams(
                            Style.dp(this@HomeActivity, 36f),
                            Style.dp(this@HomeActivity, 36f)
                        )
                    )
                    val check = CheckBox(this@HomeActivity)
                    check.text = label(app)
                    check.setTextColor(Style.ink(check.context, Style.INK))
                    check.isChecked = chosen.contains(id(app))
                    check.setOnCheckedChangeListener { v: CompoundButton?, on: Boolean ->
                        if (on) chosen.add(id(app)) else chosen.remove(id(app))
                    }
                    row.addView(check, LinearLayout.LayoutParams(-1, -2))
                    row.setOnClickListener { v: View? -> check.toggle() }
                    return row
                }
            }
        return choices
    }

    private fun filter() {
        clearLetterSpacing()
        ++letterJumpGeneration
        val hidden = hiddenApps()
        val q = search.text.toString().lowercase(Locale.getDefault())
        filtered.clear()
        for (a in apps) {
            if (!hidden!!.contains(id(a)) && text(a).search.contains(q)) filtered.add(a)
        }
        var row = 0
        for (slot in 0..<AlphabetRail.LETTERS.length) {
            sectionStart[slot] = row
            while (row < filtered.size && initial(filtered[row]) == AlphabetRail.LABELS.get(slot)) {
                row++
            }
        }
        sectionStart[sectionStart.size - 1] = filtered.size
        indexDragRows()
        invalidateLetterRows()
        adapter!!.notifyDataSetChanged()
    }

    private fun indexDragRows() {
        val last = max(0.0, (filtered.size - 1).toDouble()).toInt()
        var previous = 0
        dragRows[0] = 0f
        for (knot in 1..<dragRows.size) {
            val bottom = knot == dragRows.size - 1
            val row = if (bottom) last else sectionStart[knot - 1]
            // Empty sections and duplicate endpoint rows cannot anchor a moving gesture.
            if (!bottom && (row == sectionStart[knot] || row == 0 || row == last)) continue
            dragRows[knot] = row.toFloat()
            val from = railUnits(previous)
            val to = railUnits(knot)
            for (gap in previous + 1..<knot) {
                val fraction = (railUnits(gap) - from) / (to - from)
                dragRows[gap] = dragRows[previous] + fraction * (row - dragRows[previous])
            }
            previous = knot
        }
    }

    private fun railUnits(knot: Int): Float {
        if (knot == 0) return 0f
        if (knot == dragRows.size - 1) return AlphabetRail.LETTERS.length.toFloat()
        return knot - .5f
    }

    private fun restoreDrawerViewport() {
        val state = drawerStateToRestore
        drawerStateToRestore = null
        if (state == null || pages.page != 2) return
        val letterPadding = state.getIntArray("letterPadding")
        if (letterPadding != null) {
            letterSpacing = true
            list.setPadding(0, letterPadding[0], 0, letterPadding[1])
        }
        // The catalog loads asynchronously. Restore after the filtered rows exist.
        list.onRestoreInstanceState(state.getParcelable("viewport"))
    }

    fun reload() {
        catalogDirty = true
        if (!started) return
        val ticket = ++generation
        artworkEpoch = HomeArtworkCache.epoch()
        val cacheTicket = artworkEpoch
        val artworkConfiguration = Configuration(resources.configuration)
        val previousSignature = catalogSignature
        val textParams = drawerTextParams
        val previousPlaceholder = placeholderIcon
        val priority = LinkedHashSet(store.dock)
        rasterDp.clear()
        for (key in store.dock) {
            rasterDp[key] = IconArtwork.DOCK_DP
        }
        for (icon in store.icons) {
            priority.add(icon.component)
        }
        val persistedReady = HashMap<String?, ConstantState?>()
        for (key in priority) {
            if (icons.containsKey(key)) persistedReady[key] = icons[key]
        }
        val query = search.text.toString().lowercase(Locale.getDefault())
        val selectedIconPack = iconPack
        val dayOfMonth = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
        loader.execute(
            Runnable catalog@{
                try {
                    if (ticket != generation) return@catalog
                    val activePack = IconPack.load(this, selectedIconPack)
                    // A cold process has no ready pixels. Fill saved targets before discovery
                    // or optional wallpaper work; their first view uses a cheap initial.
                    val earlyArtwork = HashMap<String?, ConstantState?>()
                    val earlyPriority = Process.getThreadPriority(Process.myTid())
                    try {
                        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                        for (key in priority) {
                            if (ticket != generation) return@catalog
                            if (persistedReady.containsKey(key)) continue
                            val component = ComponentName.unflattenFromString(key!!) ?: continue
                            val saved: LauncherActivityInfo?
                            try {
                                saved =
                                    launcher!!.resolveActivity(
                                        Intent(Intent.ACTION_MAIN)
                                            .addCategory(Intent.CATEGORY_LAUNCHER)
                                            .setComponent(component),
                                        Process.myUserHandle()
                                    )
                            } catch (unavailable: RuntimeException) {
                                continue
                            }
                            if (saved == null) continue
                            val targetDp = rasterDp.getOrDefault(key, IconArtwork.DRAWER_DP)
                            val artwork =
                                IconArtwork.raster(
                                    this,
                                    loadIcon(saved, activePack, dayOfMonth, targetDp)
                                        .newDrawable(resources)
                                        .mutate(),
                                    targetDp,
                                    true
                                )
                            earlyArtwork[key] = artwork
                            val one = HashMap<String?, ConstantState?>()
                            one[key] = artwork
                            publishIcons(ticket, one, HashMap())
                        }
                    } finally {
                        Process.setThreadPriority(earlyPriority)
                    }
                    val fresh = ArrayList(launcher!!.getActivityList(null, Process.myUserHandle()))
                    fresh.removeIf { app: LauncherActivityInfo ->
                        app.componentName.packageName == packageName
                    }
                    val freshText = HashMap<String, AppText>()
                    val collator = Collator.getInstance()
                    for (app in fresh) {
                        if (Thread.currentThread().isInterrupted || ticket != generation) {
                            return@catalog
                        }
                        val value = AppText(app.label.toString())
                        freshText[id(app)] = value
                    }
                    fresh.sortWith(
                        Comparator { a: LauncherActivityInfo, b: LauncherActivityInfo ->
                            val left = freshText[id(a)]
                            val right = freshText[id(b)]
                            val section = left!!.initial.compareTo(right!!.initial)
                            if (section != 0) section else collator.compare(left.label, right.label)
                        }
                    )
                    val signature = StringBuilder()
                    signature
                        .append("iconPack=")
                        .append(selectedIconPack)
                        .append('\n')
                        .append(activePack?.sourceDir.orEmpty())
                        .append('\n')
                    if (activePack != null && activePack.filter.calendars.isNotEmpty()) {
                        signature.append("day=").append(dayOfMonth).append('\n')
                    }
                    for (app in fresh) {
                        signature
                            .append(id(app))
                            .append('\n')
                            .append(freshText[id(app)]!!.label)
                            .append('\n')
                            .append(app.applicationInfo.publicSourceDir)
                            .append('\n')
                    }
                    val next = signature.toString()
                    if (next == previousSignature) {
                        runOnUiThread {
                            if (!isDestroyed && ticket == generation) {
                                // A new Activity can reuse pixels before discovery. Validate the
                                // catalog, then publish its fresh handles without rerasterizing it.
                                if (apps.isEmpty()) {
                                    apps.addAll(fresh)
                                    appText.clear()
                                    appText.putAll(freshText)
                                    filter()
                                    restoreDrawerViewport()
                                }
                                catalogDirty = false
                                ensureDockArtwork()
                            }
                        }
                        return@catalog
                    }
                    // Cold rows need a cheap placeholder too: prepare once before publishing names,
                    // rather than decoding/drawing native adaptive art in each first row.
                    val readyPlaceholder =
                        previousPlaceholder
                            ?: IconArtwork.raster(
                                this,
                                packageManager.defaultActivityIcon,
                                IconArtwork.DRAWER_DP,
                                true
                            )!!
                    var firstRows = 0
                    for (app in fresh) {
                        if (freshText[id(app)]!!.search.contains(query) && firstRows++ < 16) {
                            priority.add(id(app))
                        }
                    }
                    val assets = Runnable {
                        val batch = HashMap<String?, ConstantState?>()
                        val allReady = HashMap<String, ConstantState>()
                        val textBatch = HashMap<String?, AppText>()
                        val ordered = ArrayList<LauncherActivityInfo>()
                        for (app in fresh) {
                            if (priority.contains(id(app))) ordered.add(app)
                        }
                        for (app in fresh) {
                            if (!priority.contains(id(app))) ordered.add(app)
                        }
                        val previousPriority = Process.getThreadPriority(Process.myTid())
                        var ready: HomeArtworkCache.Snapshot
                        try {
                            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                            for (app in ordered) {
                                if (Thread.currentThread().isInterrupted || ticket != generation) {
                                    return@Runnable
                                }
                                // Published AppText objects are immutable after delivery. Prepare a
                                // new
                                // value for the remaining labels, alongside their off-thread
                                // artwork.
                                val value = AppText(freshText[id(app)]!!.label)
                                value.rendered = PrecomputedText.create(value.label, textParams!!)
                                textBatch[id(app)] = value
                                val key = id(app)
                                var artwork = earlyArtwork[key]
                                if (artwork == null) {
                                    val targetDp =
                                        rasterDp.getOrDefault(key, IconArtwork.DRAWER_DP)
                                    artwork =
                                        IconArtwork.raster(
                                            this,
                                            loadIcon(app, activePack, dayOfMonth, targetDp)
                                                .newDrawable(resources)
                                                .mutate(),
                                            targetDp,
                                            priority.contains(key)
                                        )
                                }
                                batch[key] = artwork
                                if (artwork != null) allReady[key] = artwork
                                if (batch.size == 8) {
                                    publishIcons(ticket, HashMap(batch), HashMap(textBatch))
                                    batch.clear()
                                    textBatch.clear()
                                }
                            }
                            if (!batch.isEmpty()) publishIcons(ticket, batch, textBatch)
                            val labels = HashMap<String, String>()
                            for ((key, value) in freshText) {
                                labels[key] = value.label
                            }
                            ready =
                                HomeArtworkCache.Snapshot(
                                    artworkConfiguration,
                                    next,
                                    labels,
                                    allReady
                                )
                        } finally {
                            Process.setThreadPriority(previousPriority)
                        }
                        runOnUiThread {
                            if (!isDestroyed && ticket == generation) {
                                catalogSignature = next
                                catalogDirty = false
                                HomeArtworkCache.publish(cacheTicket, ready)
                                ensureDockArtwork()
                            }
                        }
                    }
                    runOnUiThread {
                        if (isDestroyed || ticket != generation) return@runOnUiThread
                        // An incomplete snapshot must reload after a lifecycle cancellation.
                        catalogSignature = ""
                        placeholderIcon = readyPlaceholder
                        apps.clear()
                        apps.addAll(fresh)
                        appText.clear()
                        appText.putAll(freshText)
                        // Keep already-ready dock/home artwork while replacements load. Removed
                        // components disappear now; new rows can show their names immediately.
                        icons.keys.retainAll(freshText.keys)
                        if (pages.page == 2) drawerStateToRestore = saveDrawerState()
                        filter()
                        restoreDrawerViewport()
                        renderDock()
                        homeGrid.refreshIcons()
                        widgetGrid.refreshIcons()
                        // Let the named catalog submit its first frame before font and artwork
                        // preparation competes for native caches/rendering resources. Never hold
                        // the serial loader waiting for UI; a hidden surface has a bounded
                        // fallback.
                        val startAssets: Runnable =
                            object : Runnable {
                                var queued: Boolean = false

                                override fun run() {
                                    if (queued) return
                                    queued = true
                                    main.removeCallbacks(this)
                                    if (!isDestroyed && ticket == generation) {
                                        loader.execute {
                                            try {
                                                assets.run()
                                            } catch (e: Exception) {
                                                Log.e("ButlerHome", "App artwork", e)
                                            }
                                        }
                                    }
                                }
                            }
                        if (root.isHardwareAccelerated) {
                            root.viewTreeObserver.registerFrameCommitCallback {
                                main.post(startAssets)
                            }
                        }
                        main.postDelayed(startAssets, 250)
                        root.invalidate()
                    }
                } catch (e: Exception) {
                    Log.e("ButlerHome", "App discovery", e)
                }
            }
        )
    }

    private fun publishIcons(
        ticket: Int,
        ready: HashMap<String?, ConstantState?>,
        readyText: HashMap<String?, AppText>
    ) {
        runOnUiThread {
            if (isDestroyed || ticket != generation) return@runOnUiThread
            icons.putAll(ready)
            appText.putAll(readyText)
            for ((key, value) in appImages) {
                val state = ready[value]
                if (state != null) key.setImageDrawable(state.newDrawable(resources).mutate())
            }
            // Update only affected visible artwork, without relaying out or filtering the list.
            for (i in 0..<list.childCount) {
                if (list.getChildAt(i) is DrawerRow) {
                    val row = list.getChildAt(i) as DrawerRow
                    val state = ready[row.iconKey]
                    if (state != null) {
                        row.image.setImageDrawable(state.newDrawable(resources).mutate())
                        row.iconSource = state
                    }
                }
            }
        }
    }

    private fun id(a: LauncherActivityInfo): String =
        componentIds.computeIfAbsent(a.componentName) { obj: ComponentName ->
            obj.flattenToString()
        }

    fun app(key: String?): LauncherActivityInfo? {
        for (a in apps) {
            if (id(a) == key) return a
        }
        // Persisted icons resolve before asynchronous app discovery on recreation.
        val component = ComponentName.unflattenFromString(key!!) ?: return null
        return try {
            launcher!!.resolveActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(component),
                Process.myUserHandle()
            )
        } catch (unavailable: RuntimeException) {
            null
        }
    }

    private fun systemIcon(app: LauncherActivityInfo): Drawable = try {
        app.getBadgedIcon(resources.displayMetrics.densityDpi)
    } catch (unavailable: RuntimeException) {
        packageManager.defaultActivityIcon
    }

    private fun loadIcon(
        app: LauncherActivityInfo,
        pack: IconPack.LoadedPack?,
        dayOfMonth: Int,
        sizeDp: Int
    ): ConstantState {
        val icon =
            pack?.loadIcon(
                this,
                app.componentName,
                { systemIcon(app) },
                Style.dp(this, sizeDp.toFloat()),
                dayOfMonth
            ) ?: systemIcon(app)
        val state = icon.constantState
        if (state != null) return state
        val size = Style.dp(this, 72f)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, size, size)
        icon.draw(Canvas(bitmap))
        val immutable = bitmap.copy(Bitmap.Config.ARGB_8888, false)
        bitmap.recycle()
        return BitmapDrawable(resources, immutable).constantState!!
    }

    fun icon(app: LauncherActivityInfo): Drawable {
        val key = id(app)
        val state = icons[key] ?: return PendingIcon(this, label(app))
        return state.newDrawable(resources).mutate()
    }

    fun defaultIcon(): Drawable {
        if (placeholderIcon == null) return PendingIcon(this, "?")
        return placeholderIcon!!.newDrawable(resources).mutate()
    }

    private fun ensureDockArtwork() {
        for (key in store.dock) {
            val app = app(key)
            if (app != null) ensureDockArtwork(app)
        }
    }

    private fun ensureDockArtwork(app: LauncherActivityInfo) {
        val key = id(app)
        rasterDp[key] = IconArtwork.DOCK_DP
        // The running catalog reads this request before rasterizing each app. Its
        // completion checks again, covering a dock edit after that app was prepared.
        if (catalogDirty || !started) return
        val state = icons[key] ?: return
        if (IconArtwork.sizeDp(state) >= IconArtwork.DOCK_DP) return
        val ticket = generation
        if (dockRasterQueued[key] == ticket) return
        dockRasterQueued[key] = ticket
        val selectedIconPack = iconPack
        val dayOfMonth = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
        loader.execute {
            var upgraded: ConstantState? = null
            val previousPriority = Process.getThreadPriority(Process.myTid())
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                if (ticket == generation) {
                    val activePack = IconPack.load(this, selectedIconPack)
                    upgraded =
                        IconArtwork.raster(
                            this,
                            loadIcon(app, activePack, dayOfMonth, IconArtwork.DOCK_DP)
                                .newDrawable(resources)
                                .mutate(),
                            IconArtwork.DOCK_DP,
                            true
                        )
                }
            } catch (unavailable: RuntimeException) {
                Log.w("ButlerHome", "Dock artwork", unavailable)
            } finally {
                Process.setThreadPriority(previousPriority)
            }
            val result = upgraded
            runOnUiThread {
                if (dockRasterQueued[key] == ticket) dockRasterQueued.remove(key)
                if (
                    result != null &&
                    !isDestroyed &&
                    ticket == generation &&
                    store.dock.contains(key)
                ) {
                    val batch = HashMap<String?, ConstantState?>()
                    batch[key] = result
                    publishIcons(ticket, batch, HashMap())
                    if (!catalogDirty) HomeArtworkCache.update(resources, artworkEpoch, key, result)
                }
            }
        }
    }

    fun launch(a: LauncherActivityInfo?) {
        if (a == null) {
            Style.toast(this, "This app is unavailable")
            return
        }
        try {
            setEditing(false)
            launcher!!.startMainActivity(a.componentName, a.user, null, null)
        } catch (e: Exception) {
            Style.toast(this, "This app is unavailable")
            reload()
        }
    }

    fun iconTile(item: HomeStore.Icon): View {
        val app = app(item.component)
        val folder = store.folders[item.component]
        val baseDescription = folder?.name ?: if (app == null) "Unavailable app" else label(app)
        val tile = FrameLayout(this)
        tile.clipChildren = false
        tile.clipToPadding = false
        val center = Style.col(this)
        center.clipChildren = false
        center.clipToPadding = false
        center.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        center.setPadding(0, Style.dp(this, 12f), 0, 0)
        val image = ImageView(this)
        image.setImageDrawable(if (app == null) defaultIcon() else icon(app))
        if (app != null) appImages[image] = id(app)
        val iconSize = Style.dp(this, 27f)
        val iconView = if (folder == null) image else folderImage(folder)
        center.addView(
            attachNotificationBadge(iconView, item.component, iconSize, tile, baseDescription),
            LinearLayout.LayoutParams(iconSize, iconSize)
        )
        val label = Style.text(
            this,
            folder?.name ?: if (app ==
                null
            ) {
                "Unavailable"
            } else {
                label(app)
            },
            12,
            Style.INK
        )
        label.gravity = Gravity.CENTER
        label.maxLines = 2
        center.addView(label, LinearLayout.LayoutParams(-1, -2))
        tile.addView(center, FrameLayout.LayoutParams(-1, -1))
        tile.contentDescription = shortcutDescription(baseDescription, item.component)
        tile.setOnClickListener { v: View? ->
            if (folder !=
                null
            ) {
                openFolder(item.component, tile, center.getChildAt(0))
            } else if (!editing) {
                launch(app)
            }
        }
        tile.setOnLongClickListener { v: View ->
            beginMove(v, item)
            true
        }
        if (editing) {
            val remove =
                Style.button(this, "−", "Remove app from home", Style.badge(this)) {
                    store.folders.remove(item.component)
                    store.icons.remove(item)
                    store.save()
                    renderLayout()
                }
            remove.textSize = 22f
            val at =
                FrameLayout.LayoutParams(
                    Style.dp(this, 32f),
                    Style.dp(this, 32f),
                    Gravity.TOP or Gravity.LEFT
                )
            tile.addView(remove, at)
        }
        return tile
    }

    private fun finishDrawerDrag() {
        drawerDrag = null
        drawerBeforeDrag = null
        for (i in 0 until dragActions.childCount) {
            dragActions.getChildAt(i).isActivated = false
        }
        dragActions.visibility = View.GONE
        syncEditBar()
    }

    private fun cancelDrawerDrag() {
        val viewport = drawerBeforeDrag
        finishDrawerDrag()
        pages.show(2, false)
        drawerStateToRestore = viewport
        restoreDrawerViewport()
    }

    private fun requestUninstall(item: DragItem) {
        val target = ComponentName.unflattenFromString(item.component ?: return) ?: return
        val request =
            Intent(Intent.ACTION_DELETE, Uri.fromParts("package", target.packageName, null))
        try {
            startActivity(request)
        } catch (e: ActivityNotFoundException) {
            Style.toast(this, "Android couldn’t open the uninstaller")
        } catch (e: SecurityException) {
            Style.toast(this, "Android blocked this uninstall request")
        }
    }

    private fun appDragShadow(source: View): DragShadowBuilder {
        if (source !is DrawerRow) return DragShadowBuilder(source)
        val icon = source.image
        return object : DragShadowBuilder(icon) {
            override fun onProvideShadowMetrics(size: Point, touch: Point) {
                val gap = Style.dp(this@HomeActivity, 20f)
                size.set(icon.width, icon.height + gap)
                touch.set(size.x / 2, size.y)
            }
        }
    }

    fun beginAppDrag(source: View, item: DragItem): Boolean {
        if (
            !source.startDragAndDrop(
                ClipData.newPlainText("App", item.component),
                appDragShadow(source),
                item,
                0
            )
        ) {
            if (drawerDrag === item) finishDrawerDrag()
            return true
        }
        if (drawerDrag === item) {
            // The drawer and its drop targets need no new widget or shortcut views.
            pages.show(1, false)
            return true
        }
        if (item.folder == null) closeFolder()
        editing = true
        if (item.placement == null) pages.show(1, false)
        main.post { this.renderLayout() }
        return true
    }

    fun beginMove(v: View, item: Placement, widgetId: Int? = null) {
        if (item is HomeStore.Icon) {
            beginAppDrag(v, DragItem(item.component, item))
            return
        }
        val wasEditing = editing
        if (!wasEditing) {
            editing = true
            syncEditBar()
        }
        val drag =
            v.startDragAndDrop(
                ClipData.newPlainText("Move", item.key),
                DragShadowBuilder(v),
                DragItem(null, item, widgetId),
                0
            )
        if (!drag || !wasEditing) main.postDelayed({ this.renderLayout() }, 80)
    }

    private fun folderImage(folder: HomeStore.Folder): View {
        val grid = android.widget.GridLayout(this).apply {
            rowCount = 2
            columnCount = 2
            background = Style.badge(this@HomeActivity)
            Style.pad(this, 3)
        }
        folder.members.take(4).forEachIndexed { i, key ->
            val image = ImageView(this)
            val memberApp = app(key)
            image.setImageDrawable(memberApp?.let { icon(it) } ?: defaultIcon())
            if (memberApp != null) appImages[image] = id(memberApp)
            grid.addView(
                image,
                android.widget.GridLayout.LayoutParams(
                    android.widget.GridLayout.spec(i / 2, 1f),
                    android.widget.GridLayout.spec(i % 2, 1f)
                ).apply {
                    width = 0
                    height = 0
                }
            )
        }
        return grid
    }

    private fun closeFolder() {
        folderOverlay?.close(false)
    }

    private fun openFolder(key: String, tile: View, anchor: View) {
        val folder = store.folders[key] ?: return
        closeFolder()
        val behind = listOf(pages, editBar)
        if (Build.VERSION.SDK_INT >= 31) {
            val radius = Style.dp(this, 4f).toFloat()
            val blur = android.graphics.RenderEffect.createBlurEffect(
                radius,
                radius,
                android.graphics.Shader.TileMode.CLAMP
            )
            behind.forEach { it.setRenderEffect(blur) }
        }
        tile.alpha = 0f
        val overlay = FolderOverlay(this, key, folder, anchor) { closed ->
            tile.alpha = 1f
            if (Build.VERSION.SDK_INT >= 31) behind.forEach { it.setRenderEffect(null) }
            root.removeView(closed)
            if (folderOverlay === closed) folderOverlay = null
            renderLayout()
        }
        folderOverlay = overlay
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.open()
    }

    private fun handleDockDrag(event: DragEvent, localX: Float): Boolean {
        val item = event.localState as? DragItem ?: return false
        val key = item.component ?: return false
        val edge = Style.dp(this, 20f)
        val step = when {
            event.action != DragEvent.ACTION_DRAG_LOCATION -> 0
            localX < edge -> -Style.dp(this, 5f)
            localX > dockScroll.width - edge -> Style.dp(this, 5f)
            else -> 0
        }
        if (step != dockScrollStep) {
            dockScroll.removeCallbacks(scrollDraggedDock)
            dockScrollStep = step
            if (step != 0) dockScroll.postOnAnimation(scrollDraggedDock)
        }
        if (event.action != DragEvent.ACTION_DRAG_LOCATION) cancelDockPreview()
        when (event.action) {
            DragEvent.ACTION_DRAG_LOCATION, DragEvent.ACTION_DROP -> {
                val offset = (localX + dockScroll.scrollX - dock.paddingLeft) / dockSlotWidth
                val slot = kotlin.math.floor(offset).toInt()
                val fraction = offset - slot
                val shown = (0 until dock.childCount).map { dock.getChildAt(it).tag as String }
                val under = shown.getOrNull(slot)
                val groupTarget = under != null && under != key && fraction in 0.26f..0.74f &&
                    key !in store.folders
                if (groupTarget) {
                    cancelDockPreview()
                    for (i in 0 until dock.childCount) {
                        dock.getChildAt(i).alpha =
                            if (i == slot) .6f else 1f
                    }
                    if (event.action == DragEvent.ACTION_DROP) {
                        val grouped = store.group(item, checkNotNull(under), null)
                        dockPreview = null
                        main.post { renderLayout() }
                        return grouped
                    }
                    return true
                }
                for (i in 0 until dock.childCount) {
                    dock.getChildAt(i).alpha = 1f
                }
                val insertion = (slot + if (fraction > .5f) 1 else 0).coerceIn(0, shown.size)
                val before = shown.drop(insertion).firstOrNull { it != key }
                val order = store.dock.toMutableList()
                order.remove(key)
                order.add(if (before == null) order.size else order.indexOf(before), key)
                if (event.action == DragEvent.ACTION_DROP) {
                    store.dock.clear()
                    store.dock.addAll(order)
                    store.icons.remove(item.placement as? HomeStore.Icon)
                    store.extract(item.folder, key)
                    store.save()
                    dockPreview = null
                    main.post { renderLayout() }
                } else if (order == (dockPreview ?: store.dock)) {
                    cancelDockPreview()
                } else if (order != pendingDockOrder) {
                    cancelDockPreview()
                    pendingDockOrder = order
                    // Crossing the gap on the way to an icon keeps the folder target in place.
                    main.postDelayed(previewDockOrder, 140)
                }
            }

            DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> {
                for (i in 0 until dock.childCount) {
                    dock.getChildAt(i).alpha = 1f
                }
                if (dockPreview != null) {
                    dockPreview = null
                    renderDock()
                }
            }
        }
        return true
    }

    private fun cancelDockPreview() {
        main.removeCallbacks(previewDockOrder)
        pendingDockOrder = null
    }

    private fun updateDockMetrics() {
        dockHeight = GlassDock.height(this, dockSizePercent)
        val dockHeightPx = Style.dp(this, dockHeight.toFloat())
        val compactIcon =
            max(40.0, min(58.0, (resources.configuration.screenWidthDp * .128f).toDouble()))
                .toFloat()
        dockIconSize = minOf(
            Style.dp(this, compactIcon * dockSizePercent / 100f),
            Style.dp(this, (dockHeight * 0.58f))
        )
        preferredDockSlotWidth = GlassDock.preferredSlotPx(
            dockIconSize,
            Style.dp(this, GlassDock.MIN_TAP_TARGET_DP.toFloat()),
            Style.dp(this, GlassDock.MIN_ICON_GAP_DP),
            Style.dp(this, GlassDock.MAX_ICON_GAP_DP),
            dockSpacingPercent
        )
        val padding = GlassDock.horizontalPaddingPx(
            dockHeightPx,
            dockIconSize,
            preferredDockSlotWidth,
            Style.dp(this, GlassDock.MIN_HORIZONTAL_PADDING_DP)
        )
        dock.setPadding(padding, 0, padding, 0)
    }

    private fun setDockSpacing(percent: Int) {
        val next = percent.coerceIn(0, 100)
        if (dockSpacingPercent == next) return
        dockSpacingPercent = next
        store.prefs.edit().putInt(DOCK_SPACING_PREF, next).apply()
        if (!::dock.isInitialized) return
        updateDockMetrics()
        dockSlotWidth = -1
        positionDock()
    }

    fun renderDock() {
        if (!::dock.isInitialized) return
        dock.removeAllViews()
        updateDockMetrics()
        dockSlotWidth = preferredDockSlotWidth
        for (key in dockPreview ?: store.dock) {
            val app = app(key)
            val folder = store.folders[key]
            if (app == null && folder == null) continue
            val name = folder?.name ?: label(checkNotNull(app))
            val baseDescription = "Open $name"
            val item = FrameLayout(this)
            item.clipChildren = false
            item.clipToPadding = false
            val image = ImageView(this)
            if (app != null) {
                image.setImageDrawable(icon(app))
                ensureDockArtwork(app)
                appImages[image] = key
            }
            val iconView = if (folder == null) image else folderImage(folder)
            item.addView(
                attachNotificationBadge(iconView, key, dockIconSize, item, baseDescription),
                FrameLayout.LayoutParams(dockIconSize, dockIconSize, Gravity.CENTER)
            )
            item.tag = key
            item.contentDescription = shortcutDescription(baseDescription, key)
            dock.addView(item, LinearLayout.LayoutParams(dockSlotWidth, -1))
            item.setOnClickListener {
                if (folder !=
                    null
                ) {
                    openFolder(key, item, item.getChildAt(0))
                } else if (!editing) {
                    launch(app)
                }
            }
            item.setOnLongClickListener { beginAppDrag(it, DragItem(key, null, fromDock = true)) }
            if (editing) {
                val remove = Style.button(this, "−", "Remove $name from dock", Style.badge(this)) {
                    store.dock.remove(key)
                    store.folders.remove(key)
                    store.save()
                    renderDock()
                }
                val size = Style.dp(this, 30f)
                item.addView(
                    remove,
                    FrameLayout.LayoutParams(
                        size,
                        size,
                        Gravity.TOP or Gravity.START
                    )
                )
            }
        }
        positionDock()
    }

    private fun positionDock() {
        if (glassDock == null) return
        val count = dock.childCount
        val emptyDropTarget = editing || drawerDrag != null
        val dockHasContent = emptyDropTarget || count > 0
        pages.homeBottom(if (dockHasContent) Style.dp(this, (dockHeight + 16).toFloat()) else 0)
        val available =
            max(
                0.0,
                (pages.width - Style.dp(this, (2 * GlassDock.sideMarginDp(this)).toFloat()))
                    .toDouble()
            )
                .toInt()
        val padding = dock.paddingLeft + dock.paddingRight
        var width = if (emptyDropTarget) minOf(available, preferredDockSlotWidth + padding) else 0
        if (count > 0 && available > 0) {
            // Compress spacing before allowing the dock to scroll.
            val minSlot =
                max(
                    Style.dp(this, GlassDock.MIN_TAP_TARGET_DP.toFloat()).toDouble(),
                    (dockIconSize + Style.dp(this, 4f)).toDouble()
                )
                    .toInt()
            val slot =
                min(
                    preferredDockSlotWidth.toDouble(),
                    max(
                        minSlot.toDouble(),
                        ((available - padding) / count).toDouble()
                    )
                )
                    .toInt()
            if (slot != dockSlotWidth) {
                dockSlotWidth = slot
                for (i in 0..<count) {
                    val child = dock.getChildAt(i)
                    val params = child.layoutParams
                    params.width = slot
                    child.layoutParams = params
                }
            }
            width = minOf(available, count * slot + padding)
            // Keep the remainder from integer slot division at the edge of a full dock.
            if (available - width < count) width = available
        }
        glassDock!!.position(started && dockHasContent && width > 0, width, dockHeight)
    }

    private fun settings() {
        if (settingsDialog != null) return
        val body = Style.col(this)
        val outerInset = Style.dp(this, 16f)
        val rowInset = Style.dp(this, 16f)
        val rowPadV = Style.dp(this, 10f)
        val lightInk = Style.useLightInk(this)
        val groupFill = if (lightInk) 0x18ffffff else 0x42ffffff
        val groupStroke = if (lightInk) 0x26ffffff else 0x1e000000
        val dividerColor = if (lightInk) 0x26ffffff else 0x1c000000
        body.setPadding(outerInset, Style.dp(this, 4f), outerInset, Style.dp(this, 12f))
        lateinit var dialog: AlertDialog

        fun addDivider(card: LinearLayout) {
            val divider = View(this).apply { setBackgroundColor(dividerColor) }
            card.addView(
                divider,
                LinearLayout.LayoutParams(-1, Style.dp(this, 0.5f).coerceAtLeast(1)).apply {
                    marginStart = rowInset
                }
            )
        }

        fun addRow(card: LinearLayout, label: String, value: String? = null, action: () -> Unit) {
            if (card.childCount > 0) addDivider(card)
            val row = Style.row(this).apply {
                minimumHeight = Style.dp(this@HomeActivity, 50f)
                setPadding(rowInset, rowPadV, rowInset, rowPadV)
                background = Style.feedback()
                addView(
                    Style.text(this@HomeActivity, label, 16, Style.INK),
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                if (value != null) {
                    addView(
                        Style.text(this@HomeActivity, value, 15, Style.MUTED).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(-2, -2).apply {
                            marginStart = Style.dp(this@HomeActivity, 12f)
                        }
                    )
                }
                addView(
                    Style.text(this@HomeActivity, "›", 19, Style.MUTED).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(-2, -2).apply {
                        marginStart = Style.dp(this@HomeActivity, 8f)
                    }
                )
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }
            card.addView(row, LinearLayout.LayoutParams(-1, -2))
        }

        fun addSection(title: String, populate: (LinearLayout) -> Unit) {
            val topGap = Style.dp(this, if (body.childCount == 0) 6f else 18f)
            val header = Style.text(this, title.uppercase(Locale.US), 12, Style.MUTED).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                letterSpacing = 0.06f
                setPadding(rowInset, topGap, rowInset, Style.dp(this@HomeActivity, 6f))
            }
            body.addView(header, LinearLayout.LayoutParams(-1, -2))
            val card = Style.col(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = Style.dp(this@HomeActivity, 16f).toFloat()
                    setColor(groupFill)
                    setStroke(Style.dp(this@HomeActivity, 1f).coerceAtLeast(1), groupStroke)
                }
                clipToOutline = true
            }
            populate(card)
            body.addView(card, LinearLayout.LayoutParams(-1, -2))
        }

        val toggle = android.widget.Switch(this).apply {
            contentDescription = "Swipe down for notifications"
            isChecked = swipeDownEnabled()
            setOnCheckedChangeListener { _, checked ->
                if (updatingSwipeDownSwitch) return@setOnCheckedChangeListener
                if (checked) {
                    if (NotificationShadeService.isEnabled(this@HomeActivity)) {
                        shadeServiceEnabled = true
                        setSwipeDownNotifications(true)
                    } else {
                        updatingSwipeDownSwitch = true
                        isChecked = false
                        updatingSwipeDownSwitch = false
                        dialog.dismiss()
                        showNotificationPermissionDialog()
                    }
                } else {
                    pendingSwipeDownEnable = false
                    setSwipeDownNotifications(false)
                }
            }
        }

        val badgesToggle = android.widget.Switch(this).apply {
            contentDescription = "Notification badges"
            isChecked = notificationBadgesEnabled()
            setOnCheckedChangeListener { _, checked ->
                if (updatingNotificationBadgesSwitch) return@setOnCheckedChangeListener
                if (checked) {
                    if (NotificationBadgeService.isEnabled(this@HomeActivity)) {
                        notificationListenerEnabled = true
                        setNotificationBadges(true)
                        NotificationBadgeService.requestRefresh(this@HomeActivity)
                        refreshNotificationBadges()
                    } else {
                        updatingNotificationBadgesSwitch = true
                        isChecked = false
                        updatingNotificationBadgesSwitch = false
                        dialog.dismiss()
                        showNotificationBadgesPermissionDialog()
                    }
                } else {
                    pendingNotificationBadgesEnable = false
                    setNotificationBadges(false)
                    refreshNotificationBadges()
                }
            }
        }

        addSection("Appearance") { card ->
            addRow(card, "Liquid Glass", liquidGlassSummary(), ::appearance)
            addRow(card, "Icon pack", iconPackSummary(), ::chooseIconPack)
            addRow(card, "Wallpaper", wallpaperSummary(), ::rotationSettings)
        }

        addSection("Home & Dock") { card ->
            addRow(card, "Dock size", "$dockSizePercent%", ::chooseDockSize)
            addRow(card, "Dock icon spacing", "$dockSpacingPercent%", ::chooseDockSpacing)
            addDivider(card)
            val toggleRow = Style.row(this).apply {
                minimumHeight = Style.dp(this@HomeActivity, 50f)
                setPadding(rowInset, rowPadV, rowInset, rowPadV)
                background = Style.feedback()
                addView(
                    Style.text(this@HomeActivity, "Swipe down for notifications", 16, Style.INK),
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                addView(
                    toggle,
                    LinearLayout.LayoutParams(-2, -2).apply {
                        marginStart = Style.dp(this@HomeActivity, 12f)
                    }
                )
                setOnClickListener { toggle.isChecked = !toggle.isChecked }
            }
            card.addView(toggleRow, LinearLayout.LayoutParams(-1, -2))
            addDivider(card)
            val badgesRow = Style.row(this).apply {
                minimumHeight = Style.dp(this@HomeActivity, 50f)
                setPadding(rowInset, rowPadV, rowInset, rowPadV)
                background = Style.feedback()
                addView(
                    Style.text(this@HomeActivity, "Notification badges", 16, Style.INK),
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                addView(
                    badgesToggle,
                    LinearLayout.LayoutParams(-2, -2).apply {
                        marginStart = Style.dp(this@HomeActivity, 12f)
                    }
                )
                setOnClickListener { badgesToggle.isChecked = !badgesToggle.isChecked }
            }
            card.addView(badgesRow, LinearLayout.LayoutParams(-1, -2))
            addRow(card, "Swipe up app", swipeUpAppSummary(), ::chooseSwipeUpApp)
        }

        addSection("Apps & Widgets") { card ->
            addRow(card, "Hidden apps", hiddenAppsSummary(), ::hiddenAppsDialog)
            if (weatherLocation!!.needsPermission()) {
                addRow(card, "Weather location", "Allow") {
                    weatherLocation!!.requestFromSettings()
                }
            }
        }

        addSection("Backup & Default Home") { card ->
            addRow(card, "Export settings") { SettingsDocuments.open(this, export = true) }
            addRow(card, "Import settings") { SettingsDocuments.open(this, export = false) }
            addRow(card, "Use as home", action = ::requestHome)
            addRow(card, "Choose another launcher") {
                try {
                    startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    Style.toast(this, "This setting isn't available")
                }
            }
        }

        val scroll = ScrollView(this).apply { addView(body) }
        dialog = Glass.Builder(this)
            .setTitle("Launcher Settings")
            .setView(scroll)
            .setPositiveButton("Done", null)
            .create()
        settingsDialog = dialog
        settingsSwipeDownSwitch = toggle
        settingsNotificationBadgesSwitch = badgesToggle
        dialog.setOnDismissListener {
            settingsDialog = null
            settingsSwipeDownSwitch = null
            settingsNotificationBadgesSwitch = null
        }
        dialog.show()
    }

    private fun liquidGlassSummary(): String = when (glass.level) {
        0 -> "Clear"
        100 -> "Tinted"
        else -> "${glass.level}%"
    }

    private fun wallpaperSummary(): String = when {
        rotation.enabled() -> "Rotating"
        rotation.hasImage() -> "Photo"
        else -> "System"
    }

    private fun hiddenAppsSummary(): String = when (val count = hiddenApps().size) {
        0 -> "None"
        1 -> "1 app"
        else -> "$count apps"
    }

    fun swipeDownNotificationsActive(): Boolean =
        swipeDownNotifications && (NotificationShadeService.isRunning() || shadeServiceEnabled)

    fun swipeUpAppActive(): Boolean = swipeUpApp.isNotEmpty()

    fun openSwipeUpApp() {
        val target = swipeUpApp
        if (target.isEmpty()) return
        launch(resolveSwipeUpApp(target))
    }

    private fun resolveSwipeUpApp(component: String): LauncherActivityInfo? {
        if (component.isEmpty()) return null
        app(component)?.let { return it }
        val pkg = ComponentName.unflattenFromString(component)?.packageName ?: return null
        return apps.firstOrNull { it.componentName.packageName == pkg }
    }

    private fun swipeUpAppSummary(): String {
        if (swipeUpApp.isEmpty()) return "None"
        return resolveSwipeUpApp(swipeUpApp)?.let(::label) ?: "Unavailable"
    }

    private fun setSwipeUpApp(component: String) {
        swipeUpApp = component
        store.prefs.edit().putString(SWIPE_UP_APP_PREF, component).apply()
    }

    private fun iconPackSummary(): String {
        if (iconPack.isEmpty()) return "Default"
        return try {
            val info = packageManager.getApplicationInfo(iconPack, 0)
            packageManager.getApplicationLabel(info).toString().ifBlank { iconPack }
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            "Unavailable"
        } catch (_: RuntimeException) {
            "Unavailable"
        }
    }

    private fun setIconPack(packageName: String) {
        if (iconPack == packageName) return
        iconPack = packageName
        store.prefs.edit().putString(ICON_PACK_PREF, packageName).apply()
        HomeArtworkCache.invalidate()
        if (packageName.isEmpty()) IconPack.clearCache()
        icons.clear()
        catalogSignature = ""
        reload()
    }

    private fun chooseIconPack() {
        val packs = IconPack.discover(this)
        val inset = Style.dp(this, 24f)
        val iconSize = Style.dp(this, 32f)
        val body = Style.col(this).apply {
            setPadding(0, Style.dp(this@HomeActivity, 4f), 0, Style.dp(this@HomeActivity, 8f))
        }
        lateinit var dialog: AlertDialog

        fun addPackRow(
            labelText: String,
            drawable: Drawable?,
            selected: Boolean,
            onPick: () -> Unit
        ) {
            val row = Style.row(this).apply {
                minimumHeight = Style.dp(this@HomeActivity, 48f)
                setPadding(
                    inset,
                    Style.dp(this@HomeActivity, 6f),
                    inset,
                    Style.dp(this@HomeActivity, 6f)
                )
                background = Style.feedback()
                setOnClickListener {
                    onPick()
                    dialog.dismiss()
                }
            }
            if (drawable != null) {
                val image = ImageView(this).apply {
                    setImageDrawable(drawable)
                }
                row.addView(
                    image,
                    LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        marginEnd = Style.dp(this@HomeActivity, 14f)
                    }
                )
            }
            row.addView(
                Style.text(this, labelText, 16, Style.INK).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, -2, 1f)
            )
            if (selected) {
                row.addView(
                    Style.title(this, "✓", 18).apply {
                        setTextColor(Style.accent(this@HomeActivity))
                    },
                    LinearLayout.LayoutParams(-2, -2).apply {
                        marginStart = Style.dp(this@HomeActivity, 12f)
                    }
                )
            }
            body.addView(row, LinearLayout.LayoutParams(-1, -2))
        }

        val defaultIconDrawable =
            try {
                getDrawable(R.drawable.ic_home)
            } catch (_: RuntimeException) {
                null
            }
        addPackRow("Default", defaultIconDrawable, iconPack.isEmpty()) {
            setIconPack("")
        }
        for (pack in packs) {
            addPackRow(pack.label, pack.icon, pack.packageName == iconPack) {
                setIconPack(pack.packageName)
            }
        }
        if (packs.isEmpty()) {
            val note =
                Style.text(
                    this,
                    "No icon packs installed yet. Install an Android icon pack app to see it here.",
                    14,
                    Style.MUTED
                ).apply {
                    setPadding(
                        inset,
                        Style.dp(this@HomeActivity, 8f),
                        inset,
                        Style.dp(this@HomeActivity, 4f)
                    )
                }
            body.addView(note, LinearLayout.LayoutParams(-1, -2))
        }
        val scroll = ScrollView(this).apply { addView(body) }
        dialog = Glass.Builder(this)
            .setTitle("Icon pack")
            .setView(scroll)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private fun chooseSwipeUpApp() {
        val all = ArrayList(apps)
        val shown = ArrayList<LauncherActivityInfo?>(all.size + 1)
        val inset = Style.dp(this, 24f)
        val body = Style.col(this).apply {
            setPadding(0, Style.dp(this@HomeActivity, 4f), 0, 0)
        }
        val query = EditText(this).apply {
            isSingleLine = true
            textSize = 16f
            setTextColor(Style.ink(this@HomeActivity, Style.INK))
            setHintTextColor(Style.ink(this@HomeActivity, Style.MUTED))
            hint = "Search apps"
            background = null
            Style.legible(this)
            val padY = Style.dp(this@HomeActivity, 10f)
            setPadding(inset, padY, inset, padY)
        }
        body.addView(query, LinearLayout.LayoutParams(-1, -2))
        val divider = View(this).apply {
            setBackgroundColor(if (Style.useLightInk(this@HomeActivity)) 0x28ffffff else 0x22000000)
        }
        body.addView(
            divider,
            LinearLayout.LayoutParams(-1, Style.dp(this, 1f)).apply {
                marginStart = inset
                marginEnd = inset
            }
        )
        val choices = ListView(this).apply {
            dividerHeight = 0
            setDivider(null)
            isVerticalScrollBarEnabled = false
        }
        lateinit var dialog: AlertDialog
        val pickerAdapter = object : BaseAdapter() {
            override fun getCount(): Int = shown.size

            override fun getItem(i: Int): Any = shown[i] ?: ""

            override fun getItemId(i: Int): Long = i.toLong()

            override fun getView(i: Int, recycled: View?, parent: ViewGroup): View {
                val entry = shown[i]
                val row = Style.row(this@HomeActivity).apply {
                    minimumHeight = Style.dp(this@HomeActivity, 48f)
                    setPadding(
                        inset,
                        Style.dp(this@HomeActivity, 6f),
                        inset,
                        Style.dp(this@HomeActivity, 6f)
                    )
                    background = Style.feedback()
                }
                val selected = if (entry == null) {
                    swipeUpApp.isEmpty()
                } else {
                    id(entry) == swipeUpApp
                }
                if (entry != null) {
                    val image = ImageView(this@HomeActivity)
                    image.setImageDrawable(icon(entry))
                    appImages[image] = id(entry)
                    val iconSize = Style.dp(this@HomeActivity, 32f)
                    row.addView(
                        image,
                        LinearLayout.LayoutParams(iconSize, iconSize).apply {
                            marginEnd = Style.dp(this@HomeActivity, 14f)
                        }
                    )
                }
                row.addView(
                    Style.text(
                        this@HomeActivity,
                        if (entry == null) "None" else label(entry),
                        16,
                        Style.INK
                    ).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(0, -2, 1f)
                )
                if (selected) {
                    row.addView(
                        Style.title(this@HomeActivity, "✓", 18).apply {
                            setTextColor(Style.accent(this@HomeActivity))
                        },
                        LinearLayout.LayoutParams(-2, -2).apply {
                            marginStart = Style.dp(this@HomeActivity, 12f)
                        }
                    )
                }
                return row
            }
        }
        fun rebuild(raw: String) {
            val needle = raw.trim().lowercase(Locale.getDefault())
            shown.clear()
            if (needle.isEmpty() || "none".contains(needle)) {
                shown.add(null)
            }
            for (entry in all) {
                val lower = label(entry).lowercase(Locale.getDefault())
                if (needle.isEmpty() || lower.contains(needle)) {
                    shown.add(entry)
                }
            }
            pickerAdapter.notifyDataSetChanged()
        }
        rebuild("")
        choices.adapter = pickerAdapter
        choices.setOnItemClickListener { _, _, position, _ ->
            val picked = shown[position]
            setSwipeUpApp(picked?.let(::id).orEmpty())
            dialog.dismiss()
        }
        query.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence, a: Int, c: Int, n: Int) = Unit

                override fun onTextChanged(s: CharSequence, a: Int, b: Int, c: Int) {
                    rebuild(s.toString())
                }

                override fun afterTextChanged(e: Editable) = Unit
            }
        )
        body.addView(choices, LinearLayout.LayoutParams(-1, -2, 1f))
        dialog = Glass.Builder(this)
            .setTitle("Swipe up app")
            .setView(body)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private fun swipeDownEnabled(): Boolean =
        swipeDownNotifications && NotificationShadeService.isEnabled(this)

    private fun setSwipeDownNotifications(enabled: Boolean) {
        swipeDownNotifications = enabled
        store.prefs.edit().putBoolean(SWIPE_DOWN_NOTIFICATIONS_PREF, enabled).apply()
    }

    private fun refreshNotificationShadeState() {
        val enabled = NotificationShadeService.isEnabled(this)
        shadeServiceEnabled = enabled
        if (pendingSwipeDownEnable) {
            pendingSwipeDownEnable = false
            if (enabled) {
                setSwipeDownNotifications(true)
                Style.toast(this, "Swipe down for notifications is on")
            }
        }
        val toggle = settingsSwipeDownSwitch ?: return
        val live = swipeDownNotifications && enabled
        if (toggle.isChecked != live) {
            updatingSwipeDownSwitch = true
            toggle.isChecked = live
            updatingSwipeDownSwitch = false
        }
    }

    private fun showNotificationPermissionDialog() {
        val body = Style.col(this)
        val side = Style.dp(this, 24f)
        body.setPadding(side, Style.dp(this, 22f), side, Style.dp(this, 14f))
        body.addView(Style.title(this, "Allow Accessibility permission", 18))
        Style.gap(body, 12)
        body.addView(
            Style.text(
                this,
                "Swipe down to open notifications needs Android’s Accessibility permission so " +
                    "Butler Home can pull down the notification shade.\n\n" +
                    "Butler Home uses this permission only to open notifications when you swipe " +
                    "down. It does not read your screen or inspect other apps.",
                15,
                Style.INK
            ).apply {
                setLineSpacing(Style.dp(this@HomeActivity, 2f).toFloat(), 1f)
            }
        )
        Style.gap(body, 20)
        lateinit var dialog: AlertDialog
        val actions = Style.row(this)
        val buttonPad = Style.dp(this, 12f)
        val cancel = Style.text(this, "Cancel", 16, Style.INK).apply {
            gravity = Gravity.CENTER
            minHeight = Style.dp(this@HomeActivity, 48f)
            setPadding(buttonPad, 0, buttonPad, 0)
            background = Style.feedback()
            setOnClickListener {
                pendingSwipeDownEnable = false
                dialog.dismiss()
            }
        }
        val open = Style.title(this, "Open Settings", 16).apply {
            setTextColor(Style.accent(this@HomeActivity))
            gravity = Gravity.CENTER
            minHeight = Style.dp(this@HomeActivity, 48f)
            setPadding(buttonPad, 0, buttonPad, 0)
            background = Style.feedback()
            setOnClickListener {
                dialog.dismiss()
                openAccessibilitySettings()
            }
        }
        actions.addView(cancel, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(View(this), LinearLayout.LayoutParams(Style.dp(this, 16f), 1))
        actions.addView(open, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(actions, LinearLayout.LayoutParams(-1, -2))
        dialog = Glass.Builder(this)
            .setView(body)
            .setOnCancelListener { pendingSwipeDownEnable = false }
            .create()
        dialog.show()
    }

    private fun openAccessibilitySettings() {
        pendingSwipeDownEnable = true
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            pendingSwipeDownEnable = false
            Style.toast(this, "Accessibility settings aren't available")
        }
    }

    fun notificationBadgesActive(): Boolean = notificationBadges && notificationListenerEnabled

    private fun notificationBadgesEnabled(): Boolean =
        notificationBadges && NotificationBadgeService.isEnabled(this)

    private fun notificationBadgeCount(key: String): Int {
        if (!notificationBadgesActive()) return 0
        return NotificationBadgeCounter.countForShortcut(
            key,
            store.folders,
            NotificationBadgeService.snapshot()
        )
    }

    fun shortcutDescription(base: String, key: String): String {
        val count = notificationBadgeCount(key)
        return when (count) {
            0 -> base
            1 -> "$base, 1 notification"
            else -> "$base, $count notifications"
        }
    }

    fun attachNotificationBadge(
        iconView: View,
        key: String,
        iconSizePx: Int,
        target: View,
        baseDescription: String
    ): FrameLayout {
        val host = FrameLayout(this)
        host.clipChildren = false
        host.clipToPadding = false
        host.addView(
            iconView,
            FrameLayout.LayoutParams(iconSizePx, iconSizePx, Gravity.CENTER)
        )
        val badge = NotificationBadgeView.attach(host, iconSizePx)
        badge.setCount(notificationBadgeCount(key))
        badgeViews[badge] = BadgeBinding(key, target, baseDescription)
        return host
    }

    private fun refreshNotificationBadges() {
        val active = notificationBadgesActive()
        val counts = if (active) NotificationBadgeService.snapshot() else emptyMap()
        for ((badge, binding) in badgeViews.entries) {
            val count = if (active) {
                NotificationBadgeCounter.countForShortcut(binding.key, store.folders, counts)
            } else {
                0
            }
            badge.setCount(count)
            binding.target.contentDescription = when (count) {
                0 -> binding.baseDescription
                1 -> "${binding.baseDescription}, 1 notification"
                else -> "${binding.baseDescription}, $count notifications"
            }
        }
    }

    private fun setNotificationBadges(enabled: Boolean) {
        notificationBadges = enabled
        store.prefs.edit().putBoolean(NOTIFICATION_BADGES_PREF, enabled).apply()
    }

    private fun refreshNotificationBadgeState() {
        val enabled = NotificationBadgeService.isEnabled(this)
        notificationListenerEnabled = enabled
        if (pendingNotificationBadgesEnable) {
            pendingNotificationBadgesEnable = false
            if (enabled) {
                setNotificationBadges(true)
                Style.toast(this, "Notification badges are on")
            }
        }
        val toggle = settingsNotificationBadgesSwitch
        if (toggle != null) {
            val live = notificationBadges && enabled
            if (toggle.isChecked != live) {
                updatingNotificationBadgesSwitch = true
                toggle.isChecked = live
                updatingNotificationBadgesSwitch = false
            }
        }
        if (notificationBadgesActive()) {
            NotificationBadgeService.requestRefresh(this)
        }
        refreshNotificationBadges()
    }

    private fun showNotificationBadgesPermissionDialog() {
        val body = Style.col(this)
        val side = Style.dp(this, 24f)
        body.setPadding(side, Style.dp(this, 22f), side, Style.dp(this, 14f))
        body.addView(Style.title(this, "Allow Notification Access", 18))
        Style.gap(body, 12)
        body.addView(
            Style.text(
                this,
                "Notification badges need Android’s Notification Access permission so " +
                    "Butler Home can count unread notifications for your apps and folders.\n\n" +
                    "Butler Home uses this permission only to count active notifications. " +
                    "It does not store or share notification messages.",
                15,
                Style.INK
            ).apply {
                setLineSpacing(Style.dp(this@HomeActivity, 2f).toFloat(), 1f)
            }
        )
        Style.gap(body, 20)
        lateinit var dialog: AlertDialog
        val actions = Style.row(this)
        val buttonPad = Style.dp(this, 12f)
        val cancel = Style.text(this, "Cancel", 16, Style.INK).apply {
            gravity = Gravity.CENTER
            minHeight = Style.dp(this@HomeActivity, 48f)
            setPadding(buttonPad, 0, buttonPad, 0)
            background = Style.feedback()
            setOnClickListener {
                pendingNotificationBadgesEnable = false
                dialog.dismiss()
            }
        }
        val open = Style.title(this, "Open Settings", 16).apply {
            setTextColor(Style.accent(this@HomeActivity))
            gravity = Gravity.CENTER
            minHeight = Style.dp(this@HomeActivity, 48f)
            setPadding(buttonPad, 0, buttonPad, 0)
            background = Style.feedback()
            setOnClickListener {
                dialog.dismiss()
                openNotificationListenerSettings()
            }
        }
        actions.addView(cancel, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(View(this), LinearLayout.LayoutParams(Style.dp(this, 16f), 1))
        actions.addView(open, LinearLayout.LayoutParams(0, -2, 1f))
        body.addView(actions, LinearLayout.LayoutParams(-1, -2))
        dialog = Glass.Builder(this)
            .setView(body)
            .setOnCancelListener { pendingNotificationBadgesEnable = false }
            .create()
        dialog.show()
    }

    private fun openNotificationListenerSettings() {
        pendingNotificationBadgesEnable = true
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (e: ActivityNotFoundException) {
            pendingNotificationBadgesEnable = false
            Style.toast(this, "Notification access settings aren't available")
        }
    }

    private fun chooseDockSize() {
        val labels = arrayOfNulls<String>(DOCK_SIZES.size)
        for (i in labels.indices) {
            labels[i] = DOCK_SIZES[i].toString() + "%"
        }
        labels[0] += " (compact)"
        labels[Arrays.binarySearch(DOCK_SIZES, GlassDock.DEFAULT_SIZE_PERCENT)] += " (default)"
        Glass.Builder(this)
            .setTitle("Dock size")
            .setSingleChoiceItems(labels, Arrays.binarySearch(DOCK_SIZES, dockSizePercent)) {
                    dialog: DialogInterface,
                    choice: Int
                ->
                dockSizePercent = DOCK_SIZES[choice]
                store.prefs.edit().putInt(DOCK_SIZE_PREF, dockSizePercent).apply()
                renderDock()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseDockSpacing() {
        if (dockSpacingDialog != null) return
        val body = Style.col(this)
        body.setPadding(
            Style.dp(this, 24f),
            Style.dp(this, 8f),
            Style.dp(this, 24f),
            Style.dp(this, 12f)
        )
        val valueLabel = Style.text(this, "$dockSpacingPercent%", 15, Style.MUTED)
        val ends = Style.row(this)
        ends.addView(
            Style.text(this, "Compact", 16, Style.INK),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        ends.addView(valueLabel)
        ends.addView(
            Style.text(this, "Wide", 16, Style.INK).apply {
                gravity = Gravity.END
            },
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        body.addView(ends)
        val slider = SeekBar(this).apply {
            max = 100
            progress = dockSpacingPercent
            contentDescription = "Dock icon spacing"
            stateDescription = "$dockSpacingPercent%"
            Style.sliderColors(this)
            setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    setDockSpacing(progress)
                    val text = "$progress%"
                    valueLabel.text = text
                    bar.stateDescription = text
                }

                override fun onStartTrackingTouch(bar: SeekBar) = Unit

                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        body.addView(slider, LinearLayout.LayoutParams(-1, Style.dp(this, 48f)))
        val dialog = Glass.Builder(this)
            .setTitle("Dock icon spacing")
            .setView(body)
            .setPositiveButton("Done", null)
            .create()
        dockSpacingDialog = dialog
        dialog.setOnDismissListener { dockSpacingDialog = null }
        dialog.show()
    }

    private fun wallpaperSize(): IntArray {
        val bounds = windowManager.currentWindowMetrics.bounds
        return intArrayOf(bounds.width(), bounds.height())
    }

    private var currentWallpaper: WallpaperRotation.Frame? = null
    private var fadeSource: LensImage? = null
    private var pendingWallpaper: WallpaperRotation.Frame? = null

    // Only data crosses a configuration relaunch. Views and animators belong to their window.
    private class RetainedHome(home: HomeActivity) {
        val apps: ArrayList<LauncherActivityInfo> = ArrayList(home.apps)
        val signature: String? = home.catalogSignature
        val text: HashMap<String?, AppText> = HashMap(home.appText)
        val icons: HashMap<String?, ConstantState?> = HashMap(home.icons)
        val configuration: Configuration = Configuration(home.resources.configuration)
        val artworkEpoch: Long = if (home.catalogDirty) -1 else home.artworkEpoch
        val wallpaper: WallpaperRotation.Frame? = home.currentWallpaper
        val previous: LensImage? = home.fadeSource
        val playTime: Long =
            if (home.wallpaperFade == null) 0 else home.wallpaperFade!!.currentPlayTime
    }

    override fun onRetainNonConfigurationInstance(): Any = RetainedHome(this)

    override fun onConfigurationChanged(configuration: Configuration) {
        super.onConfigurationChanged(configuration)
        glass.updateAppearance(root)
        // assetsPaths is handled in place so a wallpaper palette change keeps its window.
        // Resource-backed labels/icons must still be rediscovered for that configuration.
        placeholderIcon = null
        measureRow = DrawerRow()
        drawerTextParams = measureRow!!.metrics
        invalidateLetterRows()
        catalogSignature = ""
        reload()
    }

    private var wallpaperFade: ValueAnimator? = null

    private fun armWallpaperGate() {
        main.removeCallbacks(settleWallpaper)
        if (resumed && drewSinceResume && hasWindowFocus() && !touching) {
            main.postDelayed(settleWallpaper, HOME_IDLE_MS)
        }
    }

    private fun closeWallpaperGate() {
        wallpaperReady = false
        WallpaperRotation.protectTransition(true)
        main.removeCallbacks(settleWallpaper)
        wallpaperFade?.pause()
    }

    private fun openWallpaperGate() {
        if (!started || !resumed || !hasWindowFocus() || !drewSinceResume || touching) return
        wallpaperReady = true
        WallpaperRotation.protectTransition(false)
        if (!jobScheduleChecked) {
            WallpaperRotation.schedule(this)
            jobScheduleChecked = true
        }
        wallpaperFade?.resume()
        displayPendingWallpaper()
        if (rotationRequested) refreshRotation()
    }

    private fun requestRotation() {
        rotationRequested = true
        if (wallpaperReady) refreshRotation()
    }

    fun refreshRotation() {
        if (!wallpaperReady || refreshInFlight) return
        main.removeCallbacks(rotationTick)
        rotationRequested = false
        refreshInFlight = true
        val size = wallpaperSize()
        rotation.refresh(
            size[0],
            size[1],
            { wallpaperReady },
            { result: WallpaperRotation.Result ->
                refreshInFlight = false
                applyRotation(result)
                if (rotationRequested && wallpaperReady) refreshRotation()
            }
        )
    }

    private fun applyRotation(result: WallpaperRotation.Result) {
        if (result.frame != null && wallpaperFrame != result.frame.generation) {
            pendingWallpaper = result.frame
            displayPendingWallpaper()
        }
        main.removeCallbacks(rotationTick)
        if (started && rotation.enabled()) main.postDelayed(rotationTick, rotation.nextDelay())
    }

    private fun displayPendingWallpaper() {
        if (!wallpaperReady || wallpaperFade != null || pendingWallpaper == null) return
        val next = pendingWallpaper ?: return
        pendingWallpaper = null
        showWallpaper(next, if (currentWallpaper == null) null else currentWallpaper!!.lens, 0)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        highRefresh?.motion(1000)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                closeWallpaperGate()
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                touching = false
                armWallpaperGate()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun showWallpaper(
        frame: WallpaperRotation.Frame,
        previous: LensImage?,
        playTime: Long
    ) {
        currentWallpaper = frame
        wallpaperFrame = frame.generation
        val scene = WallpaperScene(frame.lens.sharp, frame.width, frame.height)
        root.background = scene
        glass.preparedBackdrop(frame.lens, frame.width, frame.height)
        if (previous != null && ValueAnimator.areAnimatorsEnabled()) {
            fadeSource = previous
            scene.previous = previous.sharp
            scene.alpha = 0
            glass.fadeFrom(previous, 0f)
            val fade = ValueAnimator.ofFloat(0f, 1f)
            wallpaperFade = fade
            fade.setDuration(WALLPAPER_FADE_MS)
            highRefresh?.motion(WALLPAPER_FADE_MS + 350)
            fade.addUpdateListener(
                AnimatorUpdateListener { anim: ValueAnimator ->
                    highRefresh?.motion(350)
                    val progress = anim.animatedValue as Float
                    scene.alpha = Math.round(progress * 255)
                    glass.fadeFrom(previous, progress)
                }
            )
            fade.addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(anim: Animator) {
                        scene.previous = null
                        scene.alpha = 255
                        glass.fadeFrom(null, 1f)
                        wallpaperFade = null
                        fadeSource = null
                        displayPendingWallpaper()
                    }
                }
            )
            fade.start()
            if (playTime > 0) fade.setCurrentPlayTime(playTime)
        }
        updateSystemBars(frame.colors)
    }

    fun chooseWallpaperFolder() {
        try {
            startActivityForResult(rotation.folderIntent(), WallpaperRotation.REQUEST_FOLDER)
        } catch (e: ActivityNotFoundException) {
            Style.toast(this, "The Android folder picker is unavailable")
        }
    }

    fun rotationSettings() {
        val body = Style.col(this)
        val inset = Style.dp(this, 24f)
        body.setPadding(inset, 0, inset, 0)
        val toggle = android.widget.Switch(this).apply {
            text = "Rotate every 30 minutes"
            setTextColor(Style.ink(context, Style.INK))
            minHeight = Style.dp(this@HomeActivity, 48f)
            isChecked = this@HomeActivity.rotation.enabled()
        }
        body.addView(toggle)
        val dialog = Glass.Builder(this)
            .setTitle("Wallpaper")
            .setView(body)
            .setPositiveButton(if (toggle.isChecked) "Choose folder" else "Choose photo") { _, _ ->
                if (toggle.isChecked) {
                    chooseWallpaperFolder()
                } else {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("image/*")
                    try {
                        startActivityForResult(intent, WallpaperRotation.REQUEST_IMAGE)
                    } catch (e: ActivityNotFoundException) {
                        Style.toast(this, "The Android image picker is unavailable")
                    }
                }
            }
            .setNegativeButton("Done", null)
            .show()
        toggle.setOnCheckedChangeListener { _, checked ->
            if (checked && !rotation.configured()) {
                dialog.dismiss()
                chooseWallpaperFolder()
            } else {
                if (checked) {
                    rotation.resume()
                    requestRotation()
                } else {
                    rotation.pause()
                    main.removeCallbacks(rotationTick)
                }
                dialog.getButton(DialogInterface.BUTTON_POSITIVE).text =
                    if (checked) "Choose folder" else "Choose photo"
            }
        }
    }

    fun appearance() {
        if (appearanceDialog != null) return
        val body = Style.col(this)
        body.setPadding(
            Style.dp(this, 24f),
            Style.dp(this, 8f),
            Style.dp(this, 24f),
            Style.dp(this, 12f)
        )
        val ends = Style.row(this)
        ends.addView(Style.text(this, "Clear", 16, Style.INK), LinearLayout.LayoutParams(0, -2, 1f))
        ends.addView(Style.text(this, "Tinted", 16, Style.INK))
        body.addView(ends)
        val slider = SeekBar(this).apply {
            max = 100
            progress = glass.level
            contentDescription = "Liquid Glass tint"
            stateDescription = "${glass.level}%"
            Style.sliderColors(this)
            setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    glass.setTintLevel(progress)
                    bar.stateDescription = "$progress%"
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
        }
        body.addView(slider, LinearLayout.LayoutParams(-1, Style.dp(this, 48f)))
        val dialog = Glass.Builder(this)
            .setTitle("Liquid Glass")
            .setView(body)
            .setPositiveButton("Done", null)
            .create()
        appearanceDialog = dialog
        dialog.setOnDismissListener { appearanceDialog = null }
        dialog.show()
    }

    private fun refreshSystemBars() {
        val ticket = ++wallpaperGeneration
        loader.execute {
            var colors =
                try {
                    wallpaper!!.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                } catch (e: SecurityException) {
                    null
                } catch (e: IllegalArgumentException) {
                    null
                }
            val result = colors
            main.post {
                if (started && wallpaperFrame!!.isEmpty() && ticket == wallpaperGeneration) {
                    updateSystemBars(result)
                }
            }
        }
    }

    /** Only public color metadata; no wallpaper image access or screenshot permission. */
    fun updateSystemBars(colors: WallpaperColors?) {
        val light =
            colors != null && (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
        val mask =
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val bars = window.insetsController
        bars?.setSystemBarsAppearance(if (light) mask else 0, mask)
        // Unknown metadata gets a quiet scrim so white system glyphs remain legible.
        systemBarShade.unknown = colors == null
        systemBarShade.invalidateSelf()
    }

    /** View-owned fallback also works when Android enforces transparent system bars. */
    private class SystemBarShade : Drawable() {
        var unknown: Boolean = true
        var top: Int = 0
        var bottom: Int = 0
        val paint: Paint = Paint()

        override fun draw(c: Canvas) {
            if (!unknown) return
            paint.color = 0x77000000
            val b = bounds
            c.drawRect(
                b.left.toFloat(),
                b.top.toFloat(),
                b.right.toFloat(),
                (b.top + top).toFloat(),
                paint
            )
            c.drawRect(
                b.left.toFloat(),
                (b.bottom - bottom).toFloat(),
                b.right.toFloat(),
                b.bottom.toFloat(),
                paint
            )
        }

        override fun setAlpha(a: Int) = Unit

        override fun setColorFilter(f: ColorFilter?) = Unit

        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun openNotifications() {
        when (NotificationShadeService.openNotifications(this)) {
            NotificationShadeService.Result.OPENED -> Unit

            NotificationShadeService.Result.LOCKED -> {
                Style.toast(this, "Unlock the phone to open notifications")
            }

            NotificationShadeService.Result.UNAVAILABLE -> {
                Style.toast(
                    this,
                    "Turn on Butler Home in Accessibility settings to open notifications"
                )
            }

            NotificationShadeService.Result.FAILED -> {
                Style.toast(this, "Notifications couldn't open")
            }
        }
    }

    private fun requestHome() {
        val r = getSystemService(RoleManager::class.java)
        if (r.isRoleAvailable(RoleManager.ROLE_HOME) && !r.isRoleHeld(RoleManager.ROLE_HOME)) {
            startActivityForResult(r.createRequestRoleIntent(RoleManager.ROLE_HOME), 50)
        } else {
            Style.toast(this, "Butler Home is already your home screen")
        }
    }

    private fun hideKeyboard() {
        if (::search.isInitialized) {
            search.clearFocus()
            root.requestFocus()
            getSystemService(InputMethodManager::class.java)
                .hideSoftInputFromWindow(search.windowToken, 0)
        }
    }

    fun goHome() {
        closeFolder()
        if (search.length() > 0) search.setText("")
        setEditing(false)
        pages.show(1, true)
    }

    private fun back() {
        folderOverlay?.let {
            if (!it.finishRename()) it.close()
            return
        }
        if (pages.drawerProgress() > 0) {
            hideKeyboard()
            pages.show(1, true)
        } else if (editing) {
            setEditing(false)
        } else {
            goHome()
        }
    }

    override fun onBackPressed() {
        back()
    }

    override fun onNewIntent(i: Intent) {
        val diagnosticBegan = returnDiagnostics!!.enter("intent")
        super.onNewIntent(i)
        intent = i
        closeWallpaperGate()
        armWallpaperGate()
        goHome()
        returnDiagnostics!!.leave("intent", diagnosticBegan)
    }

    override fun onStart() {
        val diagnosticBegan = returnDiagnostics!!.enter("start")
        super.onStart()
        started = true
        closeWallpaperGate()
        rotation.prefs.registerOnSharedPreferenceChangeListener(rotationChanged)
        if (currentWallpaper == null && rotation.hasImage()) {
            val size = wallpaperSize()
            rotation.restore(size[0], size[1]) { result: WallpaperRotation.Result ->
                if (started && currentWallpaper == null && result.frame != null) {
                    showWallpaper(result.frame, null, 0)
                }
            }
        }
        wallpaper!!.addOnColorsChangedListener(wallpaperColors, main)
        if (catalogDirty) reload()
        if (currentWallpaper == null) refreshSystemBars()
        NotificationBadgeService.addListener(notificationsChanged)
        NotificationBadgeService.requestRefresh(this)
        refreshNotificationBadges()
        widgets.start()
        returnDiagnostics!!.leave("start", diagnosticBegan)
    }

    override fun onResume() {
        val diagnosticBegan = returnDiagnostics!!.enter("resume")
        super.onResume()
        resumed = true
        refreshNotificationShadeState()
        refreshNotificationBadgeState()
        highRefresh!!.resume()
        ensureDockArtwork()
        drewSinceResume = false
        touching = false
        rotationRequested = true
        root.invalidate()
        syncWidgetVisibility()
        glassDock!!.prepareReturn()
        positionDock()
        returnDiagnostics!!.leave("resume", diagnosticBegan)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        glassDock?.leaving()
        returnDiagnostics?.leaving()
    }

    override fun onPause() {
        val diagnosticBegan = SystemClock.elapsedRealtimeNanos()
        resumed = false
        highRefresh!!.pause()
        closeWallpaperGate()
        weatherLocation!!.leave()
        super.onPause()
        returnDiagnostics?.leave("pause", diagnosticBegan)
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        val diagnosticBegan = SystemClock.elapsedRealtimeNanos()
        super.onWindowFocusChanged(focused)
        if (::root.isInitialized && started) {
            if (focused) armWallpaperGate() else closeWallpaperGate()
        }
        if (::pages.isInitialized) syncWidgetVisibility()
        returnDiagnostics?.focus(focused, diagnosticBegan)
    }

    override fun onStop() {
        val diagnosticBegan = SystemClock.elapsedRealtimeNanos()
        if (
            !isChangingConfigurations &&
            getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        ) {
            glassDock!!.leaving()
        }
        started = false
        closeWallpaperGate()
        WallpaperRotation.protectTransition(false)
        syncWidgetVisibility()
        main.removeCallbacks(rotationTick)
        rotation.prefs.unregisterOnSharedPreferenceChangeListener(rotationChanged)
        glassDock!!.hide()
        NotificationBadgeService.removeListener(notificationsChanged)
        wallpaper!!.removeOnColorsChangedListener(wallpaperColors)
        ++generation
        widgets.stop()
        super.onStop()
        returnDiagnostics!!.leave("stop", diagnosticBegan)
    }

    override fun dump(
        prefix: String,
        fd: FileDescriptor?,
        writer: PrintWriter,
        args: Array<String>?
    ) {
        if (
            args != null &&
            Arrays.asList<String>(*args).contains(HomeReturnDiagnostics.DUMP_ARGUMENT)
        ) {
            returnDiagnostics?.dump(writer)
            return
        }
        super.dump(prefix, fd, writer, args)
    }

    override fun onDestroy() {
        HomeArtworkCache.unsubscribe(catalogChanged)
        wallpaperFade?.end()
        weatherLocation!!.leave()
        returnDiagnostics?.destroy()
        loader.shutdownNow()
        rotation.close()
        glass.close()
        widgets.destroy()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun saveDrawerState(): Bundle = drawerStateToRestore ?: Bundle().apply {
        putString("query", search.text.toString())
        putParcelable("viewport", list.onSaveInstanceState())
        if (letterSpacing) {
            putIntArray("letterPadding", intArrayOf(list.paddingTop, list.paddingBottom))
        }
    }

    override fun onSaveInstanceState(s: Bundle) {
        s.putInt("page", pages.page)
        if (pages.page == 2) s.putBundle("drawer", saveDrawerState())
        super.onSaveInstanceState(s)
    }

    override fun onRequestPermissionsResult(
        request: Int,
        permissions: Array<String>,
        results: IntArray
    ) {
        super.onRequestPermissionsResult(request, permissions, results)
        if (request == WidgetWeatherLocation.REQUEST_PERMISSION) {
            weatherLocation!!.permissionResult(results)
            syncWidgetVisibility()
        }
    }

    override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        super.onActivityResult(q, r, d)
        if (SettingsDocuments.result(this, q, r, d)) return
        if (q == WallpaperRotation.REQUEST_IMAGE) {
            val image = d?.data
            if (r == RESULT_OK && image != null) {
                val size = wallpaperSize()
                Style.toast(this, "Applying wallpaper…")
                // Show the screen crop as soon as it decodes. Android can take substantially
                // longer to persist the wallpaper, particularly for detailed photographs.
                val preview = View(this)
                rotation.chooseImage(image, size[0], size[1], { crop ->
                    preview.background = WallpaperScene(crop, size[0], size[1])
                    root.addView(preview, 0, FrameLayout.LayoutParams(-1, -1))
                }) { result ->
                    result.frame?.let { frame ->
                        pendingWallpaper = null
                        wallpaperFade?.end()
                        showWallpaper(frame, null, 0)
                        main.removeCallbacks(rotationTick)
                    }
                    root.removeView(preview)
                    if (result.error != null) Style.toast(this, result.error)
                }
            }
            return
        }
        if (q == WallpaperRotation.REQUEST_FOLDER) {
            if (r == RESULT_OK && d != null) {
                val size = wallpaperSize()
                rotation.choose(
                    d.data,
                    d.flags,
                    size[0],
                    size[1]
                ) { result: WallpaperRotation.Result ->
                    applyRotation(result)
                    if (result.error != null) {
                        Style.toast(this, result.error)
                    } else {
                        Style.toast(this, "Wallpaper rotation is on")
                    }
                }
            }
            return
        }
        widgets.result(q, r, d)
    }

    companion object {
        private const val HOME_IDLE_MS: Long = 1000
        private const val DOCK_SIZE_PREF = "dockSizePercent"
        private const val DOCK_SPACING_PREF = "dockSpacingPercent"
        private const val SWIPE_DOWN_NOTIFICATIONS_PREF = "swipeDownNotifications"
        private const val NOTIFICATION_BADGES_PREF = "notificationBadges"
        private const val SWIPE_UP_APP_PREF = "swipeUpApp"
        private const val ICON_PACK_PREF = "iconPack"
        private val DOCK_SIZES = intArrayOf(100, 115, 130, 150, 175, 200)
        const val WALLPAPER_FADE_MS: Long = 1500
    }
}
