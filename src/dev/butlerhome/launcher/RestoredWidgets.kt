package dev.butlerhome.launcher

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.view.Gravity
import android.view.View
import android.widget.Button

/** A portable stack keeps its slots while Android issues new host bindings. */
internal object RestoredWidgets {
    fun button(
        home: Activity,
        id: Int,
        pick: () -> Unit,
        connect: (AppWidgetProviderInfo) -> Unit,
    ): View {
        val saved = HomeSettings.preferences(home, "layout").getString("widgetProvider$id", null)
        val component = saved?.let(ComponentName::unflattenFromString)
        val provider =
            AppWidgetManager.getInstance(home).installedProviders.firstOrNull {
                it.provider == component
            }
        val name = provider?.loadLabel(home.packageManager) ?: component?.shortClassName
        return Button(home).apply {
            text = if (name == null) "Reconnect widget" else "Reconnect widget\n$name"
            gravity = Gravity.CENTER
            setOnClickListener {
                when {
                    provider != null -> connect(provider)
                    component == null -> pick()
                    else ->
                        AlertDialog.Builder(home)
                            .setTitle("Widget app unavailable")
                            .setMessage(
                                "Install ${component.packageName} to reconnect this widget, or choose another widget for this spot."
                            )
                            .setPositiveButton("Choose widget") { _, _ -> pick() }
                            .setNegativeButton("Cancel", null)
                            .show()
                }
            }
        }
    }

    /** A replay after a process restart must not append the same binding twice. */
    fun place(ids: MutableList<Int>, id: Int, replacement: Int): Int {
        val old = ids.indexOf(replacement)
        if (replacement < -1 && old >= 0) ids[old] = id else if (id !in ids) ids.add(id)
        return ids.indexOf(id)
    }
}
