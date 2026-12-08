package dev.butlerhome.launcher

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import java.io.IOException
import java.util.concurrent.Executors
import org.json.JSONArray

internal object SettingsDocuments {
    private const val EXPORT = 910
    private const val IMPORT = 911
    private val io = Executors.newSingleThreadExecutor()

    fun open(home: Activity, export: Boolean) {
        val intent =
            Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (export) "application/json" else "*/*")
        if (export) intent.putExtra(Intent.EXTRA_TITLE, "butler-home-settings.json")
        try {
            home.startActivityForResult(intent, if (export) EXPORT else IMPORT)
        } catch (e: ActivityNotFoundException) {
            message(home, "Android’s file picker is unavailable.")
        }
    }

    fun result(home: HomeActivity, request: Int, result: Int, data: Intent?): Boolean {
        if (request != EXPORT && request != IMPORT) return false
        val uri = data?.data
        if (result != Activity.RESULT_OK || uri == null) return true
        io.execute {
            try {
                if (request == EXPORT) {
                    val settings = HomeSettings(home)
                    val document =
                        SettingsBackup.encode(
                            settings.snapshot(),
                            settings.installId(),
                            boundProviders(home)::get
                        )
                    val output =
                        home.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    SettingsBackup.write(output, document)
                    message(home, "Home settings exported.")
                } else {
                    val input = home.contentResolver.openInputStream(uri) ?: throw IOException()
                    val document = SettingsBackup.read(input)
                    // Fully validate before showing the replacement prompt.
                    val installation = HomeSettings(home).installId()
                    val bindings = boundProviders(home)
                    val settings = SettingsBackup.decode(document, installation, bindings)
                    home.runOnUiThread {
                        if (!home.isFinishing && !home.isDestroyed) {
                            confirm(home) {
                                val current = boundProviders(home)
                                val values =
                                    if (current == bindings) {
                                        settings
                                    } else {
                                        SettingsBackup.decode(document, installation, current)
                                    }
                                apply(home, values)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                message(
                    home,
                    if (request == EXPORT) {
                        "Could not write the settings file."
                    } else {
                        "Could not read a supported Butler Home backup. Your settings are " +
                            "unchanged."
                    }
                )
            }
        }
        return true
    }

    private fun boundProviders(home: Activity): Map<Int, String> {
        val manager = AppWidgetManager.getInstance(home)
        return AppWidgetHost(home, WidgetPanel.HOST)
            .appWidgetIds
            .asSequence()
            .mapNotNull { id ->
                manager.getAppWidgetInfo(id)?.provider?.flattenToString()?.let { id to it }
            }
            .toMap()
    }

    private fun confirm(home: HomeActivity, restore: () -> Unit) {
        Glass.Builder(home)
            .setTitle("Import home settings?")
            .setMessage(
                "Replace your dock, home layout, hidden apps, glass and wallpaper settings " +
                    "with this backup?"
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Import") { _, _ ->
                try {
                    restore()
                } catch (e: Exception) {
                    message(home, "Could not restore the settings.")
                }
            }
            .show()
    }

    private fun apply(home: Activity, values: Map<String, Any>) {
        val host = AppWidgetHost(home, WidgetPanel.HOST)
        val before = host.appWidgetIds.toSet()
        val stacks = JSONArray(values["stacks"] as String)
        val kept = mutableSetOf<Int>()
        for (i in 0 until stacks.length()) {
            val ids = stacks.getJSONObject(i).getJSONArray("ids")
            for (j in 0 until ids.length()) {
                kept.add(ids.getInt(j))
            }
        }
        HomeSettings(home).replace(values)
        HomeArtworkCache.invalidate()
        IconPack.clearCache()
        // Cleanup is best-effort after publication. Never delete bindings during validation.
        for (id in before - kept) {
            runCatching { host.deleteAppWidgetId(id) }
        }
        runCatching { WallpaperRotation.schedule(home) }
        val folder = values["tree"] as String
        val access =
            folder.isEmpty() ||
                home.contentResolver.persistedUriPermissions.any {
                    it.isReadPermission && it.uri == Uri.parse(folder)
                }
        val summary = buildString {
            append("Home settings imported.")
            if (kept.any { it < 0 }) append(" Tap restored widgets to reconnect them.")
            if (!access) append(" Choose the saved wallpaper folder again to grant access.")
        }
        message(home, summary)
        home.recreate()
    }

    private fun message(home: Activity, text: String) {
        home.runOnUiThread {
            Toast.makeText(home.applicationContext, text, Toast.LENGTH_LONG).show()
        }
    }
}
