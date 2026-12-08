package dev.butlerhome.launcher

import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import org.json.JSONArray
import org.json.JSONObject

/** Runs the Android JSON codec and the same staged preference writes used by Home. */
fun main() {
    val disk = MemoryFiles()
    val settings = HomeSettings(disk::file)
    val layout = disk.values("layout")
    layout["dock"] = """["example.app/.Second","example.app/.First"]"""
    layout["dockSizePercent"] = 175
    layout["dockSpacingPercent"] = 60
    layout["swipeDownNotifications"] = true
    layout["notificationBadges"] = false
    layout["swipeUpApp"] = "example.app/.First"
    layout["iconPack"] = "example.iconpack"
    layout["icons"] =
        """[{"key":"pin","page":1,"x":2,"y":4,"w":1,"h":1,"component":"example.app/.Third"}]"""
    layout["stacks"] =
        """[
      {"key":"auto","page":0,"x":1,"y":18,"w":3,"h":2,"name":"Météo ☁",
       "autoSize":true,"height":333,"selected":1,"ids":[41,42]},
      {"key":"manual","page":1,"x":0,"y":0,"w":4,"h":3,"name":"Bills",
       "autoSize":false,"height":409,"selected":0,"ids":[]}
    ]"""
    layout["schema"] = 3
    layout["pendingId"] = 99
    disk.values("drawer")["hidden"] = setOf("hidden.app/.One", "hidden.app/.Two")
    disk.values("appearance")[GlassAppearance.KEY] = 74
    disk
        .values("wallpaper_rotation")
        .putAll(
            mapOf(
                "enabled" to true,
                "setupShownVersion" to 6,
                "tree" to "content://images/tree/Family",
                "source" to "content://images/document/a",
                "changedAt" to 1744000000000L,
                "nextAt" to 1744001800000L,
                "file" to "local-cache.png"
            )
        )
    disk.values("weather_location")["asked"] = true
    val ids = mapOf(41 to "weather.app/.Daily", 42 to "weather.app/.Week")
    fun export() = SettingsBackup.encode(settings.snapshot(), settings.installId(), ids::get)
    fun restore(document: String) =
        settings.replace(SettingsBackup.decode(document, settings.installId(), ids))
    HomeStore(settings.preferences("layout")) // Exercise the launcher’s normal load and save path.
    val original = export()
    check(JSONObject(original).getJSONObject("glass").length() == 1)
    val legacy = JSONObject(original).put("version", 1)
    legacy.remove("dockSpacingPercent")
    legacy.remove("swipeDownNotifications")
    legacy.remove("notificationBadges")
    legacy.remove("swipeUpApp")
    legacy.remove("iconPack")
    val legacyGlass = JSONObject().put("frost", 12).put("curvature", 78)
    legacy.put("glass", legacyGlass)
    fun importedTint() =
        SettingsBackup.decode(legacy.toString(), settings.installId(), ids)[GlassAppearance.KEY]
    check(importedTint() == 12)
    legacyGlass.put("tintStrength", 86)
    check(importedTint() == 86)
    for (control in GlassControl.entries) {
        val invalid = JSONObject(legacy.toString())
        invalid.getJSONObject("glass").put(control.key, control.maximum + 1)
        check(runCatching { restore(invalid.toString()) }.isFailure)
    }
    val folderKey = "folder:test"
    legacy.put("version", 2).put(
        "folders",
        JSONArray().put(
            JSONObject().put("id", folderKey)
                .put("name", "Travel").put("members", legacy.getJSONArray("dock"))
        )
    )
    legacy.put("dock", JSONArray().put(folderKey))
    val v2 = SettingsBackup.decode(legacy.toString(), settings.installId(), ids)
    check(
        v2[GlassAppearance.KEY] == 86 &&
            v2["dockSpacingPercent"] == 25 &&
            v2["swipeDownNotifications"] == false &&
            v2["notificationBadges"] == true &&
            v2["swipeUpApp"] == "" &&
            v2["iconPack"] == "" &&
            JSONArray(v2["folders"] as String).getJSONObject(0).getString("name") == "Travel"
    )
    check(GlassAppearance.saved(emptyMap<String, Any>()) == GlassAppearance.DEFAULT_LEVEL)
    check(GlassAppearance.saved(mapOf(GlassAppearance.KEY to 0)) == 0)
    for (level in listOf(0, 45, 100)) {
        val tuning = GlassAppearance.tuning(level, true)
        val light = GlassAppearance.tuning(level, false)
        check(light[GlassControl.RED] > tuning[GlassControl.RED])
        check(light[GlassControl.SHINE] == tuning[GlassControl.SHINE])
        check(light[GlassControl.CURVATURE] == tuning[GlassControl.CURVATURE])
        check(tuning[GlassControl.FROST] in 0..100)
        if (level >
            0
        ) {
            check(tuning[GlassControl.TINT] > GlassAppearance.tuning(0, true)[GlassControl.TINT])
        }
    }
    val file = File.createTempFile("home-settings", ".json").also { it.deleteOnExit() }
    SettingsBackup.write(file.outputStream(), original)
    val expected = settings.snapshot() - setOf("pendingId", "file")
    check("local-cache" !in original && "pendingId" !in original)
    for (
    name in
    listOf("layout", "appearance", "drawer", "weather_location", "wallpaper_rotation")
    ) {
        disk
            .values(name)
            .clear()
    }
    check(export() != original)
    restore(SettingsBackup.read(file.inputStream()))
    check(file.delete())
    val home = HomeStore(settings.preferences("layout"))
    check(home.dock == listOf("example.app/.Second", "example.app/.First"))
    check(home.icons.single().component == "example.app/.Third")
    check(home.stacks[0].ids == listOf(41, 42) && home.stacks[0].selected == 1)
    check(home.stacks[0].autoSize && !home.stacks[1].autoSize)
    val restored = settings.snapshot()
    check(restored.keys == expected.keys)
    for ((key, value) in expected) {
        if (key in listOf("icons", "stacks", "dock")) {
            check(
                JSONArray(restored[key] as String).toString() ==
                    JSONArray(value as String).toString()
            ) {
                key
            }
        } else {
            check(restored[key] == value) { key }
        }
    }
    check(export() == original)

    val first = home.stacks.first()
    val third = checkNotNull(home.standalone(0, 2, 2))
    check(third !in home.stacks)
    third.ids.add(43)
    home.stacks.add(third)
    check(home.combine(third, first))
    check(first.ids == listOf(41, 42, 43) && first.selected == 2 && !first.autoSize)
    home.reorder(first, 43, 1)
    check(first.ids == listOf(41, 43, 42) && first.selected == 1)
    check(!home.detach(first, 43, 0, first.x, first.y))
    check(home.detach(first, 43))
    val detached = home.stacks.last()
    check(detached.ids == listOf(43) && detached.w == first.w && detached.h == first.h)
    check(home.moveMember(first, 42, detached))
    check(first.ids == listOf(41) && detached.ids == listOf(43, 42))
    val allProviders = ids + (43 to "clock.app/.Clock")
    val edited = SettingsBackup.encode(settings.snapshot(), settings.installId(), allProviders::get)
    settings.replace(SettingsBackup.decode(edited, settings.installId(), allProviders))
    val loaded = HomeStore(settings.preferences("layout"))
    check(loaded.stacks.map { it.ids } == home.stacks.map { it.ids })
    check(loaded.stacks.last().selected == 1 && loaded.stacks.last().w == detached.w)
    restore(original)

    val invalid =
        listOf(
            original.replace("\"version\": 3", "\"version\": 4"),
            original.replace("\"w\": 3", "\"w\": 9"),
            original.replace("\"id\": 42", "\"id\": 41"),
            original.replace("\"tintLevel\": 74", "\"tintLevel\": 101"),
            original.replace(
                "\"swipeDownNotifications\": true",
                "\"swipeDownNotifications\": \"yes\""
            ),
            JSONObject(original).put("notificationBadges", "yes").toString(),
            JSONObject(original).put("swipeUpApp", "invalid").toString(),
            JSONObject(original).put("swipeUpApp", 123).toString(),
            JSONObject(original).put("iconPack", "invalid").toString(),
            JSONObject(original).put("iconPack", 123).toString(),
            JSONObject(original).put("dockSpacingPercent", -1).toString(),
            JSONObject(original).put("dockSpacingPercent", 101).toString(),
            JSONObject(original).put("dockSpacingPercent", "wide").toString(),
            original + "junk",
            "{}"
        )
    for (bad in invalid) {
        check(runCatching { restore(bad) }.isFailure)
        check(export() == original)
    }
    disk.failFile = "restored_settings_2"
    check(
        runCatching { restore(SettingsBackup.encode(emptyMap<String, Any>(), "fresh") { null }) }
            .isFailure
    )
    check(export() == original)
    disk.failFile = "settings_backup_index"
    check(
        runCatching { restore(SettingsBackup.encode(emptyMap<String, Any>(), "fresh") { null }) }
            .isFailure
    )
    check(export() == original)
    disk.failFile = null

    val migrated = SettingsBackup.decode(original, "another-install", ids)
    val migratedStack = JSONArray(migrated["stacks"] as String).getJSONObject(0)
    check(migratedStack.getJSONArray("ids").toString() == "[-2,-3]")
    check(migratedStack.getInt("selected") == 1 && migratedStack.getString("name") == "Météo ☁")
    check(migrated["widgetProvider-2"] == ids[41] && migrated["widgetProvider-3"] == ids[42])
    val again = SettingsBackup.encode(migrated, "another-install") { null }
    check(SettingsBackup.decode(again, "third", emptyMap()) == migrated)
    val slots = mutableListOf(-2, -3, -4)
    check(RestoredWidgets.place(slots, 51, -3) == 1)
    check(slots == listOf(-2, 51, -4))
    check(RestoredWidgets.place(slots, 51, -3) == 1 && slots.size == 3)
    val changedBinding =
        SettingsBackup.decode(original, settings.installId(), ids + (42 to "other.app/.Clock"))
    check(
        JSONArray(changedBinding["stacks"] as String)
            .getJSONObject(0)
            .getJSONArray("ids")
            .toString() == "[41,-2]"
    )
    restore(SettingsBackup.encode(emptyMap<String, Any>(), "fresh") { null })
    check(
        settings.snapshot()["dock"] == "[]" &&
            settings.snapshot()["hidden"] == emptySet<String>() &&
            settings.snapshot()["swipeDownNotifications"] == false &&
            settings.snapshot()["notificationBadges"] == true &&
            settings.snapshot()["swipeUpApp"] == "" &&
            settings.snapshot()["iconPack"] == "" &&
            settings.snapshot()["dockSpacingPercent"] == 25
    )
    println(
        "Passed full settings round trip, replacement, invalid backups, failed write, and " +
            "portable widget slots."
    )
}

/** Models SharedPreferences committing to memory even when the disk write fails. */
private class MemoryFiles {
    var failFile: String? = null
    private val files = mutableMapOf<String, MutableMap<String, Any>>()

    fun values(name: String) = files.getOrPut(name) { mutableMapOf() }

    fun file(name: String): SharedPreferences = proxy { _, method, args ->
        val values = values(name)
        when (method) {
            "getAll" -> values.toMap()

            "getInt",
            "getString" -> {
                values[args[0]] ?: args[1]
            }

            "edit" -> {
                var clear = false
                val writes = mutableMapOf<String, Any>()
                proxy<SharedPreferences.Editor> { editor, action, valuesIn ->
                    when (action) {
                        "clear" -> {
                            clear = true
                            editor
                        }

                        "apply",
                        "commit" -> {
                            if (clear) values.clear()
                            values.putAll(writes)
                            name != failFile
                        }

                        else -> {
                            require(action.startsWith("put"))
                            writes[valuesIn[0] as String] = valuesIn[1]!!
                            editor
                        }
                    }
                }
            }

            else -> error(method)
        }
    }

    private inline fun <reified T> proxy(
        crossinline invoke: (Any, String, Array<out Any?>) -> Any?
    ): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { p, m, args ->
        invoke(p, m.name, args ?: emptyArray())
    } as T
}
