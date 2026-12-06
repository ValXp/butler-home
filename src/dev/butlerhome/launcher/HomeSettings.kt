package dev.butlerhome.launcher

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.util.UUID

/**
 * Before the first import, use the original preference files in place. Each restore stages a
 * complete replacement before publishing it with a single pointer change.
 */
internal class HomeSettings(private val file: (String) -> SharedPreferences) {
  constructor(context: Context) : this({ name -> context.getSharedPreferences(name, 0) })

  companion object {
    @JvmStatic
    fun preferences(context: Context, group: String) = HomeSettings(context).preferences(group)
  }

  private val index
    get() = file("settings_backup_index")

  fun preferences(group: String): SharedPreferences {
    val slot = index.getInt("active", 0)
    return file(if (slot == 0) group else "restored_settings_$slot")
  }

  fun snapshot(): Map<String, Any?> =
    synchronized(HomeSettings::class.java) {
      if (index.getInt("active", 0) != 0) return@synchronized preferences("layout").all.toMap()
      buildMap {
        for (group in
          listOf("layout", "drawer", "appearance", "wallpaper_rotation", "weather_location")) {
          putAll(preferences(group).all)
        }
      }
    }

  fun installId(): String =
    synchronized(HomeSettings::class.java) {
      index.getString("installation", null)
        ?: UUID.randomUUID().toString().also {
          if (!index.edit().putString("installation", it).commit())
            throw IOException("Could not save the backup identity")
        }
    }

  fun replace(values: Map<String, Any>) =
    synchronized(HomeSettings::class.java) {
      val current = index.getInt("active", 0)
      val next = if (current == 1) 2 else 1
      val editor = file("restored_settings_$next").edit().clear()
      for ((key, value) in values) {
        when (value) {
          is String -> editor.putString(key, value)
          is Int -> editor.putInt(key, value)
          is Long -> editor.putLong(key, value)
          is Boolean -> editor.putBoolean(key, value)
          is Set<*> -> editor.putStringSet(key, value.map { it as String }.toSet())
          else -> error("Unsupported setting $key")
        }
      }
      if (!editor.commit()) throw IOException("Could not save the imported settings")
      if (!index.edit().putInt("active", next).commit()) {
        index.edit().putInt("active", current).commit()
        throw IOException("Could not activate the imported settings")
      }
    }
}
