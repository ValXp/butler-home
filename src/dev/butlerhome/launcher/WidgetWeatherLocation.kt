package dev.butlerhome.launcher

import android.Manifest
import android.app.KeyguardManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.DialogInterface
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import kotlin.math.abs

/** Renew the coarse forecast area while Widgets is visible, only after Android consent. */
internal class WidgetWeatherLocation(
    private val home: HomeActivity,
    private val widgets: AppWidgetManager?,
) {
    private val locations: LocationManager? = home.getSystemService(LocationManager::class.java)
    private val keyguard: KeyguardManager? = home.getSystemService(KeyguardManager::class.java)
    private val power: PowerManager? = home.getSystemService(PowerManager::class.java)
    private val preferences: SharedPreferences = HomeSettings.preferences(home, "weather_location")
    private val main = Handler(Looper.getMainLooper())
    private var retryDelay = FIRST_RETRY_MS
    private var visited = false
    private val renew = Runnable { this.renewVisible() }
    private var request: Attempt? = null
    private var lastSample: Long = 0

    private inner class Attempt {
        val sources: MutableList<CancellationSignal> = ArrayList(2)
        val expire: Runnable = Runnable { finish(this, null) }
    }

    private fun renewVisible() {
        visited = false
        home.syncWidgetVisibility()
    }

    private fun allowed(): Boolean {
        return home.checkSelfPermission(COARSE) == PackageManager.PERMISSION_GRANTED
    }

    fun settings() {
        if (allowed()) {
            val enabled = locations != null && locations.isLocationEnabled
            val message =
                if (enabled) {
                    "The forecast uses your approximate location when the Widgets page is visible."
                } else {
                    "Android location is off. Weather uses a saved forecast until a location is available."
                }
            Glass.Builder(home)
                .setTitle("Weather location")
                .setMessage(message)
                .setPositiveButton("Done", null)
                .show()
            return
        }
        val blocked =
            preferences.getBoolean("asked", false) &&
                !home.shouldShowRequestPermissionRationale(COARSE)
        Glass.Builder(home)
            .setTitle("Weather location")
            .setMessage(
                "Use your approximate location to get the forecast from Open-Meteo when you open Widgets."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (blocked) "App permissions" else "Continue") {
                dialog: DialogInterface?,
                which: Int ->
                if (blocked) {
                    home.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", home.packageName, null),
                        )
                    )
                } else {
                    home.requestPermissions(arrayOf(COARSE), REQUEST_PERMISSION)
                }
            }
            .show()
    }

    fun permissionResult(results: IntArray) {
        if (results.size == 0) return
        preferences.edit().putBoolean("asked", true).apply()
        if (results[0] == PackageManager.PERMISSION_GRANTED) {
            leave()
            Style.toast(home, "Weather will use your approximate location")
        }
    }

    fun sync(visible: Boolean, focused: Boolean, stacks: List<HomeStore.Stack>) {
        if (!visible || !screenAvailable()) {
            leave()
            return
        }
        if (!focused || visited || !hasWeather(stacks)) return
        visited = true
        if (!allowed() || locations == null || !locations.isLocationEnabled) {
            publish(null)
            main.postDelayed(renew, REFRESH_MS)
            return
        }
        findLocation()
    }

    private fun screenAvailable(): Boolean {
        return power != null &&
            power.isInteractive &&
            keyguard != null &&
            !keyguard.isKeyguardLocked
    }

    private fun hasWeather(stacks: List<HomeStore.Stack>): Boolean {
        for (stack in stacks) {
            if (stack.page != 0) continue
            for (id in stack.ids) {
                val info = widgets!!.getAppWidgetInfo(id)
                if (
                    info != null &&
                        PROVIDER == info.provider.className &&
                        PACKAGE == info.provider.packageName
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun findLocation() {
        Log.i(TAG, "Widgets location acquisition started")
        val attempt = Attempt()
        request = attempt
        val providers: MutableList<String> = ArrayList(2)
        var recent: Location? = null
        for (provider in arrayOf<String>("fused", LocationManager.NETWORK_PROVIDER)) {
            try {
                if (!locations!!.isProviderEnabled(provider)) continue
                providers.add(provider)
                val cached = locations.getLastKnownLocation(provider)
                if (
                    usable(cached) &&
                        (recent == null ||
                            cached!!.elapsedRealtimeNanos > recent.elapsedRealtimeNanos)
                ) {
                    recent = cached
                }
            } catch (unavailable: IllegalArgumentException) {
                // Provider state can change while the launcher is visible.
            } catch (unavailable: SecurityException) {}
        }
        if (recent != null) {
            Log.i(TAG, "Fresh approximate fix from platform cache")
            finish(attempt, recent)
            return
        }
        for (provider in providers) {
            val source = CancellationSignal()
            attempt.sources.add(source)
            try {
                locations!!.getCurrentLocation(provider, source, home.mainExecutor) {
                    location: Location? ->
                    if (request != attempt) return@getCurrentLocation
                    if (usable(location)) {
                        Log.i(TAG, "Fresh approximate fix from provider")
                        finish(attempt, location)
                    } else {
                        attempt.sources.remove(source)
                        if (attempt.sources.isEmpty()) finish(attempt, null)
                    }
                }
            } catch (unavailable: IllegalArgumentException) {
                attempt.sources.remove(source)
            } catch (unavailable: SecurityException) {
                attempt.sources.remove(source)
            }
        }
        if (attempt.sources.isEmpty()) {
            finish(attempt, null)
        } else {
            main.postDelayed(attempt.expire, FIX_TIMEOUT_MS)
        }
    }

    private fun finish(attempt: Attempt, location: Location?) {
        if (request != attempt) return
        cancel()
        if (!visited || !screenAvailable()) return
        val fresh = if (allowed() && usable(location)) location else null
        if (fresh == null) Log.i(TAG, "No fresh approximate fix while Widgets was visible")
        publish(fresh)
        main.postDelayed(renew, if (fresh != null) REFRESH_MS else retryDelay)
        retryDelay =
            if (fresh != null) {
                FIRST_RETRY_MS
            } else {
                minOf(REFRESH_MS, retryDelay * 2)
            }
    }

    private fun usable(location: Location?): Boolean {
        if (location == null) return false
        val age = SystemClock.elapsedRealtime() - location.elapsedRealtimeNanos / 1000000L
        return age >= 0 &&
            age <= MAX_FIX_AGE_MS &&
            java.lang.Double.isFinite(location.latitude) &&
            java.lang.Double.isFinite(location.longitude) &&
            abs(location.latitude) <= 90 &&
            abs(location.longitude) <= 180
    }

    private fun cancel() {
        val attempt = request ?: return
        request = null
        main.removeCallbacks(attempt.expire)
        for (source in attempt.sources) {
            source.cancel()
        }
    }

    fun leave() {
        if (request != null) Log.i(TAG, "Widgets location canceled before a fix")
        visited = false
        main.removeCallbacks(renew)
        retryDelay = FIRST_RETRY_MS
        cancel()
    }

    private fun publish(location: Location?) {
        if (
            home.packageManager.checkSignatures(home.packageName, PACKAGE) !=
                PackageManager.SIGNATURE_MATCH
        ) {
            Log.i(TAG, "Weather location receiver signature unavailable")
            return
        }
        lastSample = maxOf(SystemClock.elapsedRealtime(), lastSample + 1)
        val intent =
            Intent(CompanionConfig.PACKAGE + ".WEATHER_LOCATION")
                .setComponent(ComponentName(PACKAGE, PACKAGE + ".LauncherActionReceiver"))
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("requestedAtElapsedMs", lastSample)
        if (location != null) {
            intent
                .putExtra("latitudeCell", cell(location.latitude))
                .putExtra("longitudeCell", cell(location.longitude))
                .putExtra("fixAtElapsedMs", location.elapsedRealtimeNanos / 1000000L)
        }
        home.sendBroadcast(intent)
        Log.i(
            TAG,
            if (location == null) {
                "Weather location sent without a fix"
            } else {
                "Weather location sent with an approximate fix"
            },
        )
    }

    companion object {
        const val REQUEST_PERMISSION: Int = 4821
        private const val COARSE = Manifest.permission.ACCESS_COARSE_LOCATION
        private const val PACKAGE = CompanionConfig.PACKAGE
        private const val PROVIDER = PACKAGE + ".WeatherWidget"
        private const val TAG = "ButlerWeather"
        private const val MAX_FIX_AGE_MS: Long = 90000
        private const val FIX_TIMEOUT_MS: Long = 25000

        private const val REFRESH_MS = (15 * 60000).toLong()
        private const val FIRST_RETRY_MS: Long = 60000

        @JvmStatic
        fun cell(degrees: Double): Int {
            return Math.round(degrees * 20).toInt()
        }
    }
}
