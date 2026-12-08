package dev.butlerhome.launcher

import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Version 1 contains launcher choices. Android permissions, widget RemoteViews, image caches,
 * diagnostic logs, and unfinished picker operations are device state.
 */
internal object SettingsBackup {
    private const val FORMAT = "butler-home-settings"
    private const val INTERVAL_MINUTES = 30
    private const val DEFAULT_DOCK_SPACING_PERCENT = 25

    fun write(output: OutputStream, document: String) {
        output.bufferedWriter(Charsets.UTF_8).use { it.write(document) }
    }

    fun read(input: InputStream): String =
        InputStreamReader(input, Charsets.UTF_8.newDecoder()).buffered().use { it.readText() }

    private fun JSONObject.text(key: String) = get(key) as String

    private fun JSONObject.flag(key: String) = get(key) as Boolean

    private fun JSONObject.integer(key: String, range: IntRange): Int {
        val value = get(key)
        require(value is Int && value in range) { "Invalid $key" }
        return value
    }

    private fun JSONObject.time(key: String): Long {
        val value = get(key)
        require(value is Long || value is Int) { "Invalid $key" }
        return (value as Number).toLong().also { require(it >= 0) }
    }

    private val packagePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")

    private fun packageName(value: String): String {
        require(packagePattern.matches(value)) { "Invalid package name" }
        return value
    }

    private fun component(value: String): String {
        val slash = value.indexOf('/')
        require(slash > 0 && slash < value.lastIndex && value.lastIndexOf('/') == slash)
        return value
    }

    fun encode(values: Map<String, *>, installation: String, provider: (Int) -> String?): String {
        fun jsonArray(key: String) = JSONArray(values[key] as String? ?: "[]")
        val stacks = jsonArray("stacks")
        for (i in 0 until stacks.length()) {
            val stack = stacks.getJSONObject(i)
            val ids = stack.remove("ids") as JSONArray
            val widgets = JSONArray()
            for (j in 0 until ids.length()) {
                val id = ids.getInt(j)
                val name =
                    (if (id > 0) provider(id) else null) ?: values["widgetProvider$id"] as String?
                widgets.put(JSONObject().put("id", id).put("provider", name ?: JSONObject.NULL))
            }
            stack.put("widgets", widgets)
        }
        val hidden = (values["hidden"] as? Set<*>)?.map { it as String }?.sorted().orEmpty()
        return JSONObject()
            .put("format", FORMAT)
            .put("version", 3)
            .put("folders", jsonArray("folders"))
            .put("installation", installation)
            .put("dock", jsonArray("dock"))
            .put("dockSizePercent", values["dockSizePercent"] ?: 130)
            .put(
                "dockSpacingPercent",
                values["dockSpacingPercent"] ?: DEFAULT_DOCK_SPACING_PERCENT
            )
            .put("swipeDownNotifications", values["swipeDownNotifications"] ?: false)
            .put("notificationBadges", values["notificationBadges"] ?: true)
            .put("swipeUpApp", values["swipeUpApp"] ?: "")
            .put("iconPack", values["iconPack"] ?: "")
            .put("icons", jsonArray("icons"))
            .put("stacks", stacks)
            .put("hiddenApps", JSONArray(hidden))
            .put("glass", JSONObject().put("tintLevel", GlassAppearance.saved(values)))
            .put(
                "wallpaper",
                JSONObject()
                    .put("enabled", values["enabled"] ?: false)
                    .put("intervalMinutes", INTERVAL_MINUTES)
                    .put("folder", values["tree"] ?: "")
                    .put("lastImage", values["source"] ?: "")
                    .put("changedAt", values["changedAt"] ?: 0L)
                    .put("nextAt", values["nextAt"] ?: 0L)
                    .put("setupShownVersion", values["setupShownVersion"] ?: 0)
            )
            .put("weatherLocationPromptShown", values["asked"] ?: false)
            .toString(2)
    }

    fun decode(
        document: String,
        installation: String,
        boundProviders: Map<Int, String>
    ): Map<String, Any> {
        val reader = JSONTokener(document)
        val root = reader.nextValue() as JSONObject
        require(
            reader.nextClean() == '\u0000' &&
                root.text("format") == FORMAT &&
                root.integer("version", 1..3) in 1..3
        ) {
            "Unsupported settings backup"
        }
        val sameInstall = root.text("installation") == installation
        val folders = if (root.getInt("version") >= 2) root.getJSONArray("folders") else JSONArray()
        if (root.getInt("version") == 2) require(folders.length() > 0)
        val folderIds = mutableSetOf<String>()
        val placedFolders = mutableSetOf<String>()
        for (i in 0 until folders.length()) {
            val folder = folders.getJSONObject(i)
            val id = folder.text("id")
            require(id.startsWith("folder:") && '/' !in id && folderIds.add(id))
            folder.text("name")
            val members = folder.getJSONArray("members")
            require(members.length() >= 2)
            require(
                (0 until members.length()).map {
                    component(members.get(it) as String)
                }.distinct().size ==
                    members.length()
            )
        }
        fun shortcut(value: String): String {
            if (value !in folderIds) return component(value)
            require(placedFolders.add(value))
            return value
        }
        fun components(key: String): List<String> {
            val array = root.getJSONArray(key)
            val list = (0 until array.length()).map {
                if (key ==
                    "dock"
                ) {
                    shortcut(array.get(it) as String)
                } else {
                    component(array.get(it) as String)
                }
            }
            require(list.distinct().size == list.size)
            return list
        }
        val values =
            mutableMapOf<String, Any>(
                "schema" to 3,
                "folders" to folders.toString(),
                "dock" to JSONArray(components("dock")).toString(),
                "hidden" to components("hiddenApps").toSet(),
                "dockSizePercent" to root.integer("dockSizePercent", 100..200),
                "dockSpacingPercent" to
                    if (root.has("dockSpacingPercent")) {
                        root.integer("dockSpacingPercent", 0..100)
                    } else {
                        DEFAULT_DOCK_SPACING_PERCENT
                    },
                "swipeDownNotifications" to
                    if (root.has("swipeDownNotifications")) {
                        root.flag("swipeDownNotifications")
                    } else {
                        false
                    },
                "notificationBadges" to
                    if (root.has("notificationBadges")) {
                        root.flag("notificationBadges")
                    } else {
                        true
                    },
                "swipeUpApp" to
                    if (root.has("swipeUpApp")) {
                        root.text("swipeUpApp").also { if (it.isNotEmpty()) component(it) }
                    } else {
                        ""
                    },
                "iconPack" to
                    if (root.has("iconPack")) {
                        root.text("iconPack").also { if (it.isNotEmpty()) packageName(it) }
                    } else {
                        ""
                    },
                "asked" to root.flag("weatherLocationPromptShown")
            )
        require(values["dockSizePercent"] in setOf(100, 115, 130, 150, 175, 200)) {
            "Invalid dock size"
        }
        val glass = root.getJSONObject("glass")
        values[GlassAppearance.KEY] = if (root.getInt("version") == 3) {
            glass.integer("tintLevel", 0..100)
        } else {
            val legacy = mutableMapOf<String, Int>()
            for (control in GlassControl.entries) {
                if (control == GlassControl.FROST || control == GlassControl.CURVATURE ||
                    glass.has(control.key)
                ) {
                    legacy[control.key] =
                        glass.integer(control.key, control.minimum..control.maximum)
                }
            }
            // Older documents included two surface opacities. Validate and discard them.
            for (key in listOf("dockGlassOpacity", "drawerGlassOpacity")) {
                if (glass.has(key)) glass.integer(key, 0..100)
            }
            GlassAppearance.saved(legacy)
        }
        val wallpaper = root.getJSONObject("wallpaper")
        wallpaper.integer("intervalMinutes", INTERVAL_MINUTES..INTERVAL_MINUTES)
        for ((field, key) in listOf("folder" to "tree", "lastImage" to "source")) {
            val uri = wallpaper.text(field)
            require(uri.isEmpty() || (uri.startsWith("content://") && uri.length > 10))
            values[key] = uri
        }
        values["enabled"] = wallpaper.flag("enabled")
        require(values["enabled"] != true || values["tree"] != "")
        for (key in listOf("changedAt", "nextAt")) {
            values[key] = wallpaper.time(key)
        }
        values["setupShownVersion"] = wallpaper.integer("setupShownVersion", 0..Int.MAX_VALUE)
        val keys = mutableSetOf<String>()
        val rows = List(2) { mutableMapOf<Int, Int>() }
        val seenIds = mutableSetOf<Int>()
        var placeholder = -2
        for (group in listOf("stacks", "icons")) {
            val items = root.getJSONArray(group)
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                val key = item.text("key")
                require(key.isNotEmpty() && keys.add(key))
                val page = item.integer("page", 0..1)
                val width = item.integer("w", 1..4)
                val height = item.integer("h", 1..6)
                val x = item.integer("x", 0..4 - width)
                val y =
                    item.integer("y", 0..(if (page == 1) 6 - height else Int.MAX_VALUE - height))
                val mask = ((1 shl width) - 1) shl x
                for (row in y until y + height) {
                    val occupied = rows[page][row] ?: 0
                    require(occupied and mask == 0) { "Overlapping home items" }
                    rows[page][row] = occupied or mask
                }
                if (group == "icons") {
                    shortcut(item.text("component"))
                    continue
                }
                item.text("name")
                item.flag("autoSize")
                item.integer("selected", 0..Int.MAX_VALUE)
                item.integer("height", 120..600)
                val widgets = item.remove("widgets") as JSONArray
                val ids = JSONArray()
                for (j in 0 until widgets.length()) {
                    val widget = widgets.getJSONObject(j)
                    val old = widget.get("id") as Int
                    require(old != 0 && old != -1 && seenIds.add(old))
                    val raw = widget.get("provider")
                    val name = if (raw === JSONObject.NULL) null else component(raw as String)
                    if (sameInstall && old > 0 && name != null && boundProviders[old] == name) {
                        ids.put(old)
                    } else {
                        val id = placeholder--
                        if (name != null) values["widgetProvider$id"] = name
                        ids.put(id)
                    }
                }
                item.put("ids", ids)
            }
            values[group] = items.toString()
        }
        require(placedFolders == folderIds)
        return values
    }
}
