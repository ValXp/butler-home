package dev.butlerhome.launcher

import android.content.Context
import android.util.Log
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Local layout only. Existing widget IDs and dock order survive schema upgrades. */
internal class HomeStore(@JvmField val prefs: android.content.SharedPreferences) {
    constructor(context: Context) : this(HomeSettings.preferences(context, "layout"))

    open class Placement {
        @JvmField var key: String = UUID.randomUUID().toString()

        @JvmField var page = 1

        @JvmField var x = 0

        @JvmField var y = 0

        @JvmField var w = 1

        @JvmField var h = 1
    }

    class Stack : Placement() {
        @JvmField var name = "Widgets"

        @JvmField var ids = ArrayList<Int>()

        @JvmField var maxHostHeightPx = 0

        @JvmField var selected = 0

        @JvmField var height = 240

        @JvmField var autoSize = true

        init {
            page = 0
            w = 4
            h = 2
        }
    }

    class Icon : Placement() {
        lateinit var component: String
    }

    class DragItem(
        val component: String?,
        val placement: Placement?,
        val widgetId: Int? = null,
        val fromDock: Boolean = false,
        val folder: String? = null
    )

    class Folder(var name: String, val members: MutableList<String>)
    val folders = linkedMapOf<String, Folder>()

    @JvmField val dock = ArrayList<String>()

    @JvmField val stacks = ArrayList<Stack>()

    @JvmField val icons = ArrayList<Icon>()

    init {
        load()
    }

    fun load() {
        readArray("folders", "folder") { items, i ->
            val json = items.getJSONObject(i)
            val members = json.getJSONArray("members")
            folders[json.getString("id")] = Folder(
                json.getString("name"),
                MutableList(members.length()) { members.getString(it) }
            )
        }
        readArray("dock", "dock") { items, i ->
            val id = items.getString(i)
            if (id !in dock) dock.add(id)
        }
        readArray("stacks", "widget") { items, i ->
            stacks.add(readStack(items.getJSONObject(i), i))
        }
        readArray("icons", "icon") { items, i ->
            val json = items.getJSONObject(i)
            val icon = Icon()
            readPosition(json, icon)
            icon.component = json.getString("component")
            icons.add(icon)
        }
        repairOverlaps()
        save()
    }

    private inline fun readArray(key: String, label: String, read: (JSONArray, Int) -> Unit) {
        try {
            val items = JSONArray(prefs.getString(key, "[]"))
            for (i in 0 until items.length()) {
                read(items, i)
            }
        } catch (error: JSONException) {
            Log.e("ButlerHome", "Invalid " + label + " state", error)
        }
    }

    private fun readStack(json: JSONObject, index: Int): Stack = Stack().apply {
        readPosition(json, this)
        key = json.getString("key")
        name = json.optString("name", "Widgets")
        selected = json.optInt("selected")
        autoSize = json.optBoolean("autoSize", false)
        height = json.optInt("height", 240).coerceIn(120, 600)
        if (!json.has("page")) {
            page = 0
            y = index * 2
            h = Math.round(height / 120f).coerceIn(1, 4)
        }
        val savedIds = json.getJSONArray("ids")
        for (i in 0 until savedIds.length()) {
            val id = savedIds.getInt(i)
            if (id !in ids) ids.add(id)
        }
    }

    private fun readPosition(json: JSONObject, p: Placement) {
        p.key = json.optString("key", p.key)
        p.page = if (json.optInt("page", p.page) == 0) 0 else 1
        p.x = json.optInt("x").coerceIn(0, COLS - 1)
        p.y = json.optInt("y").coerceAtLeast(0)
        p.w = json.optInt("w", p.w).coerceIn(1, COLS)
        p.h = json.optInt("h", p.h).coerceIn(1, HOME_ROWS)
    }

    private fun repairOverlaps() {
        val accepted = ArrayList<Placement>()
        for (p in placements()) {
            if (!vacant(p, p.page, p.x, p.y, p.w, p.h, accepted)) {
                val free =
                    findFree(p, p.page, p.w, p.h, accepted)
                        ?: run {
                            p.page = 0
                            checkNotNull(findFree(p, 0, p.w, p.h, accepted))
                        }
                p.x = free[0]
                p.y = free[1]
            }
            accepted.add(p)
        }
    }

    fun placements() = ArrayList<Placement>(stacks.size + icons.size).apply {
        addAll(stacks)
        addAll(icons)
    }

    @JvmOverloads
    fun vacant(
        moving: Placement?,
        page: Int,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        all: List<Placement> = placements()
    ): Boolean {
        if (x < 0 || y < 0 || x + w > COLS || (page == 1 && y + h > HOME_ROWS)) return false
        return all.none {
            it !== moving &&
                it.page == page &&
                x < it.x + it.w &&
                x + w > it.x &&
                y < it.y + it.h &&
                y + h > it.y
        }
    }

    @JvmOverloads
    fun findFree(
        p: Placement?,
        page: Int,
        w: Int,
        h: Int,
        all: List<Placement> = placements()
    ): IntArray? {
        val end = if (page == 1) HOME_ROWS else maxOf(12, all.size * 6 + 6)
        for (y in 0 until end) {
            for (x in 0 until COLS) {
                if (vacant(p, page, x, y, w, h, all)) return intArrayOf(x, y)
            }
        }
        return null
    }

    fun move(p: Placement, page: Int, x: Int, y: Int): Boolean {
        if (!vacant(p, page, x, y, p.w, p.h)) return false
        p.page = page
        p.x = x
        p.y = y
        save()
        return true
    }

    fun standalone(page: Int, width: Int, height: Int): Stack? {
        val at = findFree(null, page, width, height) ?: return null
        return Stack().also {
            it.page = page
            it.w = width
            it.h = height
            it.x = at[0]
            it.y = at[1]
        }
    }

    fun stackAt(page: Int, x: Int, y: Int, source: Stack): Stack? = stacks.firstOrNull {
        it !== source &&
            it.page == page &&
            x in it.x until it.x + it.w &&
            y in it.y until it.y + it.h
    }

    fun combine(source: Stack, target: Stack): Boolean {
        if (
            source === target ||
            source !in stacks ||
            target !in stacks ||
            source.ids.isEmpty() ||
            pendingStack() == source.key
        ) {
            return false
        }
        target.selected = target.ids.size + source.selected.coerceIn(source.ids.indices)
        target.ids.addAll(source.ids)
        target.autoSize = false
        stacks.remove(source)
        save()
        return true
    }

    fun detach(
        source: Stack,
        id: Int,
        page: Int = source.page,
        x: Int? = null,
        y: Int? = null
    ): Boolean {
        if (source.ids.size < 2 || id !in source.ids) return false
        val tile = standalone(page, source.w, source.h) ?: return false
        if (x != null && y != null) {
            if (!vacant(null, page, x, y, tile.w, tile.h)) return false
            tile.x = x
            tile.y = y
        }
        val selected = source.ids.getOrNull(source.selected)
        source.ids.remove(id)
        source.selected = source.ids.indexOf(selected).coerceAtLeast(0)
        tile.ids.add(id)
        tile.autoSize = false
        stacks.add(tile)
        save()
        return true
    }

    fun moveMember(source: Stack, id: Int, target: Stack): Boolean {
        if (source === target || source.ids.size < 2 || id !in source.ids) return false
        val selected = source.ids.getOrNull(source.selected)
        source.ids.remove(id)
        source.selected = source.ids.indexOf(selected).coerceAtLeast(0)
        target.ids.add(id)
        target.selected = target.ids.lastIndex
        target.autoSize = false
        save()
        return true
    }

    fun reorder(stack: Stack, id: Int, index: Int) {
        if (id !in stack.ids || index !in stack.ids.indices) return
        val selected = stack.ids.getOrNull(stack.selected)
        stack.ids.remove(id)
        stack.ids.add(index, id)
        stack.selected = stack.ids.indexOf(selected).coerceAtLeast(0)
        save()
    }

    private fun replaceShortcut(old: String, replacement: String?, icon: Icon?) {
        if (icon != null) {
            if (replacement == null) icons.remove(icon) else icon.component = replacement
        } else {
            val i = dock.indexOf(old)
            if (i >= 0) {
                dock.removeAt(i)
                if (replacement != null && replacement !in dock) dock.add(i, replacement)
            }
        }
    }

    fun extract(folderKey: String?, member: String) {
        val folder = folders[folderKey] ?: return
        if (!folder.members.remove(member) || folder.members.size > 1) return
        val key = checkNotNull(folderKey)
        replaceShortcut(
            key,
            folder.members.firstOrNull(),
            icons.firstOrNull {
                it.component == key
            }
        )
        folders.remove(key)
    }

    fun canGroup(item: DragItem, target: String): Boolean {
        val key = item.component ?: return false
        if (key == target || key in folders || item.folder == target) return false
        return folders[target]?.members?.contains(key) != true
    }

    fun group(item: DragItem, target: String, icon: Icon?): Boolean {
        if (!canGroup(item, target)) return false
        val key = checkNotNull(item.component)
        val existing = folders[target]
        if (existing == null) {
            val id = "folder:" + UUID.randomUUID()
            folders[id] = Folder("Folder", mutableListOf(target, key))
            replaceShortcut(target, id, icon)
        } else {
            existing.members.add(key)
        }
        icons.remove(item.placement as? Icon)
        if (item.fromDock) dock.remove(key)
        extract(item.folder, key)
        save()
        return true
    }

    fun placeShortcut(item: DragItem, x: Int, y: Int): Boolean {
        val component = item.component ?: return false
        val source = item.placement as? Icon
        if (x !in 0 until COLS || y !in 0 until HOME_ROWS) return false
        if (!vacant(source, 1, x, y, 1, 1)) {
            val neighbor =
                icons.firstOrNull { it.page == 1 && it.x == x && it.y == y } ?: return false
            val space =
                source?.takeIf { it.page == 1 }?.let { intArrayOf(it.x, it.y) }
                    ?: findFree(null, 1, 1, 1)
                    ?: return false
            neighbor.x = space[0]
            neighbor.y = space[1]
        }
        val icon = source ?: Icon().also {
            it.component = component
            icons.add(it)
        }
        icon.page = 1
        icon.x = x
        icon.y = y
        if (item.fromDock) dock.remove(component)
        extract(item.folder, component)
        save()
        return true
    }

    fun save() {
        val savedStacks = JSONArray()
        val savedIcons = JSONArray()
        try {
            for (stack in stacks) {
                savedStacks.put(
                    position(stack)
                        .put("autoSize", stack.autoSize)
                        .put("name", stack.name)
                        .put("selected", stack.selected)
                        .put("height", stack.height)
                        .put("ids", JSONArray(stack.ids))
                )
            }
            for (icon in icons) {
                savedIcons.put(position(icon).put("component", icon.component))
            }
        } catch (error: JSONException) {
            throw IllegalStateException(error)
        }
        val folderJson = JSONArray().apply {
            for ((id, folder) in folders) {
                put(
                    JSONObject().put("id", id)
                        .put("name", folder.name).put("members", JSONArray(folder.members))
                )
            }
        }.toString()
        val dockJson = JSONArray(dock).toString()
        val stacksJson = savedStacks.toString()
        val iconsJson = savedIcons.toString()
        if (
            prefs.getInt("schema", 0) == 3 &&
            folderJson == prefs.getString("folders", "") &&
            dockJson == prefs.getString("dock", "") &&
            stacksJson == prefs.getString("stacks", "") &&
            iconsJson == prefs.getString("icons", "")
        ) {
            return
        }
        prefs
            .edit()
            .putString("folders", folderJson)
            .putString("dock", dockJson)
            .putString("stacks", stacksJson)
            .putString("icons", iconsJson)
            .putInt("schema", 3)
            .apply()
    }

    private fun position(p: Placement) = JSONObject()
        .put("key", p.key)
        .put("page", p.page)
        .put("x", p.x)
        .put("y", p.y)
        .put("w", p.w)
        .put("h", p.h)

    fun find(key: String?) = stacks.firstOrNull { it.key == key }

    fun pending() = prefs.getInt("pendingId", -1)

    @JvmOverloads
    fun pending(id: Int, key: String?, replacement: Int = 0, provider: String? = null) {
        prefs
            .edit()
            .putInt("pendingId", id)
            .putString("pendingStack", key)
            .putInt("pendingReplacement", replacement)
            .putString("pendingProvider", provider)
            .commit()
    }

    fun clearPending() {
        prefs
            .edit()
            .remove("pendingId")
            .remove("pendingStack")
            .remove("pendingProvider")
            .remove("pendingReplacement")
            .commit()
    }

    fun pendingStack() = prefs.getString("pendingStack", "").orEmpty()

    companion object {
        const val COLS = 4
        const val HOME_ROWS = 6
    }
}
